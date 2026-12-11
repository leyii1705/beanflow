package vn.beanflow.coffee.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.EmployeeRepository;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real Mailpit on loopback; the temporary employee and credentials are rolled back. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow",
 "app.password-recovery.enabled=true","app.password-recovery.local-mailpit=true",
 "app.password-recovery.secret=mailpit-test-only-secret-at-least-32-bytes", "app.password-recovery.sender=test@beanflow.local",
 "spring.mail.host=127.0.0.1","spring.mail.port=1025","spring.mail.username=","spring.mail.password=",
 "spring.mail.properties.mail.smtp.auth=false","spring.mail.properties.mail.smtp.starttls.enable=false",
 "spring.mail.properties.mail.smtp.starttls.required=false","app.seed-data=false","app.startup-upgrade=false","app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_MAILPIT_ROLLBACK_TEST",matches="true")
@AutoConfigureMockMvc(print=org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE,printOnlyOnFailure=false) @Transactional
class MailpitRecoveryRollbackTest {
 @Autowired PasswordRecoveryService recovery; @Autowired EmployeeRepository employees; @Autowired PasswordEncoder passwords;
 @Autowired ObjectMapper json; @Autowired JdbcTemplate jdbc; @Autowired EntityManager entities; @Autowired MockMvc mvc;
 final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
 String httpGet(String path) throws Exception { return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:8025"+path)).GET().build(),HttpResponse.BodyHandlers.ofString()).body(); }
 String messageCode(String email, Set<String> seen) throws Exception {
  var syncs=TransactionSynchronizationManager.getSynchronizations(); syncs.get(syncs.size()-1).afterCommit();
  for(int attempt=0;attempt<50;attempt++) {
   JsonNode list=json.readTree(httpGet("/api/v1/messages"));
   for(JsonNode message:list.path("messages")) {
    String id=message.path("ID").asText();
    if (!id.isBlank() && !seen.contains(id) && message.toString().toLowerCase(Locale.ROOT).contains(email)) {
     JsonNode detail=json.readTree(httpGet("/api/v1/message/"+id));
     var matcher=Pattern.compile("(?<![0-9])[0-9]{6}(?![0-9])").matcher(detail.path("Text").asText());
     if (matcher.find()) {seen.add(id); return matcher.group();}
    }
   }
   Thread.sleep(100);
  }
  fail("Không tìm thấy thư OTP thử nghiệm trong Mailpit"); return null;
 }
 @Test void otpIsDeliveredAndChangesOnlyTemporaryAccount() throws Exception {
  assertEquals("beanflow",jdbc.queryForObject("select current_database()",String.class));
  String username="mailpit"+UUID.randomUUID().toString().substring(0,8), email=username+"@example.invalid";
  var employee=employees.saveAndFlush(Employee.builder().username(username).fullName("Rollback mail test").role(Employee.Role.CASHIER).active(true).password(passwords.encode("BeforePassword123")).build());
  Set<String> seen=new HashSet<>();
  recovery.beginEnrollment(employee.getId(),email,"127.0.0.9");
  recovery.verifyEnrollment(employee.getId(),email,messageCode(email,seen),"127.0.0.9");
  String requestBody=json.writeValueAsString(Map.of("email",email));
  String response=mvc.perform(post("/api/auth/forgot-password").contentType("application/json").content(requestBody)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  assertTrue(json.readTree(response).path("localMailpit").asBoolean());
  String code=messageCode(email,seen);
  assertFalse(response.contains(code));
  String verifyBody=json.writeValueAsString(Map.of("email",email,"otp",code));
  String verifyResponse=mvc.perform(post("/api/auth/verify-reset-otp").contentType("application/json").content(verifyBody)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  assertFalse(verifyResponse.contains(code));
  String token=json.readTree(verifyResponse).path("resetToken").asText();
  String resetBody=json.writeValueAsString(Map.of("token",token,"password","AfterPassword123","confirmation","AfterPassword123"));
  mvc.perform(post("/api/auth/reset-password").contentType("application/json").content(resetBody)).andExpect(status().isOk());
  entities.flush(); entities.clear();
  mvc.perform(get("/api/auth/me").session(vn.beanflow.coffee.SessionLogin.login(mvc,username,"AfterPassword123"))).andExpect(status().isOk());
  vn.beanflow.coffee.SessionLogin.attempt(mvc,username,"BeforePassword123").andExpect(status().isUnauthorized());
  assertEquals(2,seen.size());
 }
}
