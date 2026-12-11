package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.EmployeeRepository;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fake mail and temporary account exist only inside the rolled-back transaction. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow",
 "app.password-recovery.enabled=true","app.password-recovery.secret=test-only-32-byte-secret-not-for-production",
 "app.password-recovery.sender=test@example.invalid","spring.mail.host=test.invalid","spring.mail.username=test","spring.mail.password=test",
 "app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_RECOVERY_ROLLBACK_TEST", matches="true")
@AutoConfigureMockMvc
@Transactional
class PasswordRecoveryRollbackTest {
 @Autowired PasswordRecoveryService recovery; @Autowired JdbcTemplate jdbc; @Autowired EmployeeRepository employees;
 @Autowired PasswordEncoder passwords; @Autowired MockMvc mvc; @Autowired jakarta.persistence.EntityManager entities;
 @MockBean JavaMailSender mail;
 private long rateFloor;
 private String deliveredCode() {
  var syncs=TransactionSynchronizationManager.getSynchronizations();
  syncs.get(syncs.size()-1).afterCommit();
  var captor=ArgumentCaptor.forClass(SimpleMailMessage.class);
  verify(mail,timeout(3000).times(1)).send(captor.capture()); clearInvocations(mail);
  var m=Pattern.compile("(?<![0-9])[0-9]{6}(?![0-9])").matcher(captor.getValue().getText());
  assertTrue(m.find()); return m.group();
 }
 private void releaseCooldown() { jdbc.update("update password_recovery_rate_events set created_at=created_at-interval '2 minutes' where id>?",rateFloor); }
 @Test void verifiedEmailOtpResetAndLogin() throws Exception {
  assertEquals("beanflow",jdbc.queryForObject("select current_database()",String.class));
  rateFloor=jdbc.queryForObject("select coalesce(max(id),0) from password_recovery_rate_events",Long.class);
  String username="recover"+UUID.randomUUID().toString().substring(0,8);
  Employee person=employees.saveAndFlush(Employee.builder().username(username).fullName("Rollback fixture").password(passwords.encode("OldPass123456")).role(Employee.Role.CASHIER).active(true).build());
  Employee other=employees.saveAndFlush(Employee.builder().username("other"+UUID.randomUUID().toString().substring(0,8)).fullName("Other fixture").password(passwords.encode("OtherPass1234")).role(Employee.Role.CASHIER).active(true).build());
  String email=username+"@example.invalid", ip="127.0.0.1";
  recovery.beginEnrollment(person.getId(),email,ip); String enrollmentOtp=deliveredCode();
  recovery.verifyEnrollment(person.getId(),email,enrollmentOtp,ip);
  assertEquals(1,jdbc.queryForObject("select count(*) from employee_verified_emails where employee_id=? and lower(email)=?",Integer.class,person.getId(),email));
  recovery.requestReset(email,ip); String oldOtp=deliveredCode();
  assertThrows(ResponseStatusException.class,()->recovery.requestReset(email,ip));
  assertThrows(ResponseStatusException.class,()->recovery.verifyReset(email,oldOtp.equals("000000")?"000001":"000000",ip));
  releaseCooldown(); recovery.requestReset(email,ip); String currentOtp=deliveredCode();
  if (!oldOtp.equals(currentOtp)) assertThrows(ResponseStatusException.class,()->recovery.verifyReset(email,oldOtp,ip));
  String token=recovery.verifyReset(email,currentOtp,ip);
  assertNotEquals(currentOtp,jdbc.queryForObject("select otp_hash from password_recovery_challenges where token_hash is not null and employee_id=?",String.class,person.getId()));
  assertNotEquals(token,jdbc.queryForObject("select token_hash from password_recovery_challenges where token_hash is not null and employee_id=?",String.class,person.getId()));
  assertThrows(ResponseStatusException.class,()->recovery.verifyReset(email,currentOtp,ip));
  assertThrows(ResponseStatusException.class,()->recovery.reset(token,"weak","weak",ip));
  assertThrows(ResponseStatusException.class,()->recovery.reset(token,"NewPassword1234","Different1234",ip));
  assertThrows(ResponseStatusException.class,()->recovery.reset("a".repeat(43),"NewPassword1234","NewPassword1234",ip));
  recovery.reset(token,"123456","123456",ip);
  assertThrows(ResponseStatusException.class,()->recovery.reset(token,"NewPassword1234","NewPassword1234",ip));
  entities.flush(); entities.clear();
  String hash=employees.findById(person.getId()).orElseThrow().getPassword();
  assertTrue(passwords.matches("123456",hash)); assertFalse(passwords.matches("OldPass123456",hash));
  assertTrue(passwords.matches("OtherPass1234",employees.findById(other.getId()).orElseThrow().getPassword()));
  mvc.perform(get("/api/auth/me").session(vn.beanflow.coffee.SessionLogin.login(mvc,username,"AfterPassword123"))).andExpect(status().isOk());
  vn.beanflow.coffee.SessionLogin.attempt(mvc,username,"BeforePassword123").andExpect(status().isUnauthorized());
 }
 @Test void expiredAndBruteForceRequestsAreRejected() {
  rateFloor=jdbc.queryForObject("select coalesce(max(id),0) from password_recovery_rate_events",Long.class);
  String username="expire"+UUID.randomUUID().toString().substring(0,8), email=username+"@example.invalid", ip="127.0.0.2";
  Employee person=employees.saveAndFlush(Employee.builder().username(username).fullName("Rollback expiry fixture").password(passwords.encode("OldPass123456")).role(Employee.Role.CASHIER).active(true).build());
  recovery.beginEnrollment(person.getId(),email,ip); recovery.verifyEnrollment(person.getId(),email,deliveredCode(),ip);
  recovery.requestReset(email,ip); String expiredOtp=deliveredCode();
  jdbc.update("update password_recovery_challenges set expires_at=now()-interval '1 second' where employee_id=? and purpose='RESET' and used_at is null",person.getId());
  assertThrows(ResponseStatusException.class,()->recovery.verifyReset(email,expiredOtp,ip));
  releaseCooldown(); recovery.requestReset(email,ip); String code=deliveredCode(); String wrong=code.equals("000000")?"000001":"000000";
  for (int i=0;i<5;i++) assertThrows(ResponseStatusException.class,()->recovery.verifyReset(email,wrong,ip));
  assertThrows(ResponseStatusException.class,()->recovery.verifyReset(email,code,ip));
  releaseCooldown(); recovery.requestReset(email,ip); String next=deliveredCode(); String token=recovery.verifyReset(email,next,ip);
  jdbc.update("update password_recovery_challenges set token_expires_at=now()-interval '1 second' where employee_id=? and token_hash is not null",person.getId());
  assertThrows(ResponseStatusException.class,()->recovery.reset(token,"NewPassword1234","NewPassword1234",ip));
  for(int i=0;i<15;i++) recovery.requestReset("unknown"+i+"@example.invalid","127.0.0.3");
  assertEquals(429,assertThrows(ResponseStatusException.class,()->recovery.requestReset("unknown15@example.invalid","127.0.0.3")).getStatusCode().value());
  verifyNoInteractions(mail);
 }
}
