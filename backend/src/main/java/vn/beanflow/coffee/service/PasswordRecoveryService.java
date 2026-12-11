package vn.beanflow.coffee.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Password recovery is disabled until SMTP, sender and a separate HMAC secret are configured. */
@Service
public class PasswordRecoveryService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final PasswordEncoder passwords;
    private final ObjectProvider<JavaMailSender> mail;
    private final boolean enabled;
    private final String secret, sender, smtpHost, smtpUser, smtpPassword;
    private final boolean localMailpit, smtpAuth, starttlsEnabled, starttlsRequired;
    private final int smtpPort;
    private final SecureRandom random = new SecureRandom();
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(PasswordRecoveryService.class);
    private final ThreadPoolExecutor mailQueue = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(100), r -> { Thread t=new Thread(r,"beanflow-recovery-mail"); t.setDaemon(true); return t; }, new ThreadPoolExecutor.AbortPolicy());

    public PasswordRecoveryService(JdbcTemplate jdbc, TransactionTemplate tx, PasswordEncoder passwords,
            ObjectProvider<JavaMailSender> mail,
            @Value("${app.password-recovery.enabled:false}") boolean enabled,
            @Value("${app.password-recovery.secret:}") String secret,
            @Value("${app.password-recovery.sender:}") String sender,
            @Value("${spring.mail.host:}") String smtpHost,
            @Value("${spring.mail.username:}") String smtpUser,
            @Value("${spring.mail.password:}") String smtpPassword,
            @Value("${app.password-recovery.local-mailpit:false}") boolean localMailpit,
            @Value("${spring.mail.port:25}") int smtpPort,
            @Value("${spring.mail.properties.mail.smtp.auth:true}") boolean smtpAuth,
            @Value("${spring.mail.properties.mail.smtp.starttls.enable:true}") boolean starttlsEnabled,
            @Value("${spring.mail.properties.mail.smtp.starttls.required:true}") boolean starttlsRequired) {
        this.jdbc=jdbc; this.tx=tx; this.passwords=passwords; this.mail=mail;
        this.enabled=enabled; this.secret=secret; this.sender=sender; this.smtpHost=smtpHost; this.smtpUser=smtpUser; this.smtpPassword=smtpPassword;
        this.localMailpit=localMailpit; this.smtpPort=smtpPort; this.smtpAuth=smtpAuth; this.starttlsEnabled=starttlsEnabled; this.starttlsRequired=starttlsRequired;
    }

    private void requireConfigured() {
        boolean localSafe = localMailpit && "127.0.0.1".equals(smtpHost) && smtpPort==1025
                && smtpUser.isBlank() && smtpPassword.isBlank() && !smtpAuth && !starttlsEnabled && !starttlsRequired;
        boolean authenticatedTls = !localMailpit && !smtpHost.isBlank() && !smtpUser.isBlank() && !smtpPassword.isBlank()
                && smtpAuth && starttlsEnabled && starttlsRequired;
        if (!enabled || secret.getBytes(StandardCharsets.UTF_8).length < 32 || sender.isBlank() || !(localSafe || authenticatedTls) || mail.getIfAvailable()==null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Chức năng khôi phục mật khẩu chưa được cấu hình.");
        // Local Mailpit: sending is asynchronous, so check the SMTP port up front (same for every email; no enumeration).
        if (localSafe && !localSmtpReachable())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Mailpit chưa chạy (127.0.0.1:1025); không gửi được mã xác nhận. Khởi động lại BeanFlow bằng start-beanflow-jar.cmd.");
    }
    private boolean localSmtpReachable() {
        try (java.net.Socket socket = new java.net.Socket()) { socket.connect(new java.net.InetSocketAddress("127.0.0.1", 1025), 800); return true; }
        catch (java.io.IOException e) { return false; }
    }
    public boolean isLocalMailpit() { return enabled && localMailpit && "127.0.0.1".equals(smtpHost) && smtpPort==1025; }
    private String digest(String value) {
        try {
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException("Không thể tạo mã bảo mật", e); }
    }
    private static String normalize(String email) {
        if (email==null || email.length()>254 || !email.trim().matches("(?i)^[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\\.[a-z]{2,63}$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email không hợp lệ.");
        return email.trim().toLowerCase(Locale.ROOT);
    }
    private void throttle(String identity, String ip, String action, int identityLimit, int ipLimit, int seconds) {
        String ih=digest("identity:"+identity), ph=digest("ip:"+ip);
        Boolean allowed=tx.execute(s -> {
            jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", r->{}, "reset-ip:"+ph);
            jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", r->{}, "reset-id:"+ih);
            LocalDateTime since=LocalDateTime.now().minusSeconds(seconds);
            int a=jdbc.queryForObject("select count(*) from password_recovery_rate_events where identity_hash=? and action=? and created_at>=?",Integer.class,ih,action,since);
            int b=jdbc.queryForObject("select count(*) from password_recovery_rate_events where ip_hash=? and action=? and created_at>=?",Integer.class,ph,action,since);
            boolean ok=a<identityLimit && b<ipLimit;
            if (ok) jdbc.update("insert into password_recovery_rate_events(identity_hash,ip_hash,action) values (?,?,?)",ih,ph,action);
            return ok;
        });
        if (!Boolean.TRUE.equals(allowed)) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Vui lòng thử lại sau.");
    }
    private String otp() { return String.format(Locale.ROOT,"%06d",random.nextInt(1_000_000)); }
    private void send(String email,String code) {
        SimpleMailMessage message=new SimpleMailMessage(); message.setFrom(sender); message.setTo(email);
        message.setSubject("BeanFlow - Ma xac nhan");
        message.setText("Mã xác nhận BeanFlow: "+code+". Mã có hiệu lực 5 phút. Không chia sẻ mã này.");
        mail.getObject().send(message);
    }
    private void sendAfterCommit(String email,String code) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { mailQueue.execute(() -> { if (email!=null) try { send(email,code); } catch (org.springframework.mail.MailException ignored) { LOG.warn("Không gửi được email xác minh."); } }); }
                catch (RejectedExecutionException ignored) { LOG.warn("Hàng đợi email xác minh đang đầy."); }
            }
        });
    }
    private void challenge(long employeeId,String email,String purpose) {
        LocalDateTime now=LocalDateTime.now();
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))",r->{},"recovery-account:"+employeeId);
        var old=new HashSet<>(jdbc.queryForList("select otp_hash from password_recovery_challenges where employee_id=? and purpose=? and lower(email)=? and expires_at>?",String.class,employeeId,purpose,email,now));
        String code;
        do { code=otp(); } while (old.contains(digest(purpose+":"+email+":"+code)));
        jdbc.update("update password_recovery_challenges set used_at=? where employee_id=? and purpose=? and used_at is null",now,employeeId,purpose);
        jdbc.update("insert into password_recovery_challenges(employee_id,purpose,email,otp_hash,created_at,expires_at) values (?,?,?,?,?,?)",
                employeeId,purpose,email,digest(purpose+":"+email+":"+code),now,now.plusMinutes(5));
        sendAfterCommit(email,code);
    }
    public void requestReset(String rawEmail,String ip) {
        requireConfigured(); String email=normalize(rawEmail);
        throttle(email,ip,"REQUEST",1,15,60);
        tx.executeWithoutResult(s -> {
            var ids=jdbc.queryForList("select e.id from employees e join employee_verified_emails v on v.employee_id=e.id where e.active and lower(v.email)=?",Long.class,email);
            if (!ids.isEmpty()) challenge(ids.get(0),email,"RESET"); else sendAfterCommit(null,null);
        });
    }
    public void beginEnrollment(long employeeId,String rawEmail,String ip) {
        requireConfigured(); String email=normalize(rawEmail); throttle(email,ip,"ENROLL",1,15,60);
        tx.executeWithoutResult(s -> {
            if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from employees where id=? and active)",Boolean.class,employeeId)))
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            challenge(employeeId,email,"ENROLL");
        });
    }
    private Map<String,Object> lockedChallenge(String email,String purpose) {
        var rows=jdbc.queryForList("select c.* from password_recovery_challenges c join employees e on e.id=c.employee_id where lower(c.email)=? and c.purpose=? and c.used_at is null and e.active order by c.created_at desc,c.id desc limit 1 for update of c",email,purpose);
        return rows.isEmpty()?null:rows.get(0);
    }
    private void lockChallengeAccount(String email,String purpose) {
        var ids=jdbc.queryForList("select employee_id from password_recovery_challenges where lower(email)=? and purpose=? and used_at is null order by created_at desc,id desc limit 1",Long.class,email,purpose);
        if (!ids.isEmpty()) jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))",r->{},"recovery-account:"+ids.get(0));
    }
    private boolean valid(Map<String,Object> row,String email,String purpose,String code) {
        if (row==null || row.get("verified_at")!=null || ((Number)row.get("failures")).intValue()>=5 ||
                !((Timestamp)row.get("expires_at")).toLocalDateTime().isAfter(LocalDateTime.now())) return false;
        boolean match=code!=null && code.matches("[0-9]{6}") && MessageDigest.isEqual(((String)row.get("otp_hash")).getBytes(StandardCharsets.US_ASCII),digest(purpose+":"+email+":"+code).getBytes(StandardCharsets.US_ASCII));
        if (!match) jdbc.update("update password_recovery_challenges set failures=failures+1 where id=?",row.get("id"));
        return match;
    }
    public String verifyReset(String rawEmail,String code,String ip) {
        requireConfigured(); String email=normalize(rawEmail); throttle(email,ip,"VERIFY",20,50,3600);
        String token=tx.execute(s->{
            lockChallengeAccount(email,"RESET");
            var row=lockedChallenge(email,"RESET");
            if (!valid(row,email,"RESET",code)) return null;
            byte[] bytes=new byte[32]; random.nextBytes(bytes); String raw=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            jdbc.update("update password_recovery_challenges set verified_at=?,token_hash=?,token_expires_at=? where id=?",LocalDateTime.now(),digest("token:"+raw),LocalDateTime.now().plusMinutes(5),row.get("id"));
            return raw;
        });
        if (token==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mã không hợp lệ hoặc đã hết hạn.");
        return token;
    }
    public void verifyEnrollment(long employeeId,String rawEmail,String code,String ip) {
        requireConfigured(); String email=normalize(rawEmail); throttle(email,ip,"VERIFY",20,50,3600);
        Boolean ok=tx.execute(s->{
            lockChallengeAccount(email,"ENROLL");
            var row=lockedChallenge(email,"ENROLL");
            if (row==null || ((Number)row.get("employee_id")).longValue()!=employeeId || !valid(row,email,"ENROLL",code)) return false;
            jdbc.update("insert into employee_verified_emails(employee_id,email,verified_at) values (?,?,?) on conflict(employee_id) do update set email=excluded.email,verified_at=excluded.verified_at",employeeId,email,LocalDateTime.now());
            jdbc.update("update password_recovery_challenges set used_at=? where employee_id=? and used_at is null",LocalDateTime.now(),employeeId);
            return true;
        });
        if (!Boolean.TRUE.equals(ok)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mã không hợp lệ hoặc đã hết hạn.");
    }
    public void reset(String token,String password,String confirmation,String ip) {
        requireConfigured();
        if (token==null || !token.matches("[A-Za-z0-9_-]{43}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Liên kết không hợp lệ.");
        throttle("token:"+token,ip,"RESET",5,30,3600);
        if (password==null || !password.equals(confirmation) || password.length()<6 || password.getBytes(StandardCharsets.UTF_8).length>72)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mật khẩu cần ít nhất 6 ký tự và hai ô phải trùng nhau.");
        Boolean ok=tx.execute(s->{
            var ids=jdbc.queryForList("select employee_id from password_recovery_challenges where token_hash=? and purpose='RESET' and used_at is null",Long.class,digest("token:"+token));
            if (ids.isEmpty()) return false;
            jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))",r->{},"recovery-account:"+ids.get(0));
            var rows=jdbc.queryForList("select c.* from password_recovery_challenges c join employees e on e.id=c.employee_id join employee_verified_emails v on v.employee_id=e.id and lower(v.email)=lower(c.email) where c.token_hash=? and c.purpose='RESET' and c.used_at is null and e.active for update of c",digest("token:"+token));
            if (rows.isEmpty()) return false;
            var row=rows.get(0);
            if (row.get("verified_at")==null || row.get("token_expires_at")==null || !((Timestamp)row.get("token_expires_at")).toLocalDateTime().isAfter(LocalDateTime.now())) return false;
            long id=((Number)row.get("employee_id")).longValue();
            jdbc.update("update employees set password=? where id=?",passwords.encode(password),id);
            jdbc.update("update password_recovery_challenges set used_at=? where employee_id=? and used_at is null",LocalDateTime.now(),id);
            return true;
        });
        if (!Boolean.TRUE.equals(ok)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Liên kết không hợp lệ hoặc đã hết hạn.");
    }
}
