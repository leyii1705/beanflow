package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.SessionLogin;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.EmployeeRepository;
import java.util.Base64;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_sec_test_20261204",
        "spring.jpa.hibernate.ddl-auto=validate", "app.seed-data=false", "app.startup-upgrade=false", "app.initialize-sizes=false"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "BEANFLOW_SECURITY_ISOLATED_TEST", matches = "true")
@Transactional
class SessionSecurityIsolatedTest {
    @Autowired MockMvc mvc; @Autowired EmployeeRepository employees; @Autowired PasswordEncoder encoder; @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager em;
    static final String PW = "Sec-test-2026!";

    Employee user(Employee.Role role) {
        assertEquals("beanflow_sec_test_20261204", jdbc.queryForObject("select current_database()", String.class));
        String tag = "sec" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        return employees.saveAndFlush(Employee.builder().username(tag).fullName(tag).password(encoder.encode(PW)).role(role).active(true).build());
    }

    @Test void loginCreatesSessionAndLegacyHeaderIsRejected() throws Exception {
        Employee e = user(Employee.Role.MANAGER);
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        String legacy = Base64.getEncoder().encodeToString((e.getUsername() + ":" + PW).getBytes());
        mvc.perform(get("/api/auth/me").header("X-BeanFlow-Auth", legacy)).andExpect(status().isUnauthorized());
        MockHttpSession s = SessionLogin.login(mvc, e.getUsername(), PW);
        mvc.perform(get("/api/auth/me").session(s)).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("MANAGER"))
                .andExpect(jsonPath("$.password").doesNotExist());
        SessionLogin.attempt(mvc, e.getUsername(), "wrong").andExpect(status().isUnauthorized());
        SessionLogin.attempt(mvc, "no-such-user", PW).andExpect(status().isUnauthorized());
    }

    @Test void csrfHeaderAndOriginAreEnforcedOnStateChangingRequests() throws Exception {
        Employee e = user(Employee.Role.MANAGER);
        MockHttpSession s = SessionLogin.login(mvc, e.getUsername(), PW);
        mvc.perform(post("/api/auth/logout").session(s)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").session(s).header("X-BeanFlow-Request", "1").header("Host", "localhost:8080")
                .header("Origin", "http://evil.example")).andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/me").session(s)).andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout").session(s).header("X-BeanFlow-Request", "1").header("Host", "localhost:8080")
                .header("Origin", "http://localhost:8080")).andExpect(status().isNoContent());
    }

    @Test void logoutInvalidatesSession() throws Exception {
        Employee e = user(Employee.Role.CASHIER);
        MockHttpSession s = SessionLogin.login(mvc, e.getUsername(), PW);
        mvc.perform(post("/api/auth/logout").session(s).header("X-BeanFlow-Request", "1")).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(s)).andExpect(status().isUnauthorized());
    }

    @Test void rolesAreStillEnforcedWithSession() throws Exception {
        Employee cashier = user(Employee.Role.CASHIER);
        MockHttpSession s = SessionLogin.login(mvc, cashier.getUsername(), PW);
        mvc.perform(get("/api/employees").session(s)).andExpect(status().isForbidden());
        Employee manager = user(Employee.Role.MANAGER);
        mvc.perform(get("/api/employees").session(SessionLogin.login(mvc, manager.getUsername(), PW))).andExpect(status().isOk());
    }

    @Test void sessionDiesWhenAccountDeactivatedPasswordChangedOrRoleChanged() throws Exception {
        Employee a = user(Employee.Role.CASHIER); MockHttpSession sa = SessionLogin.login(mvc, a.getUsername(), PW);
        a.setActive(false); employees.saveAndFlush(a); em.clear();
        mvc.perform(get("/api/auth/me").session(sa)).andExpect(status().isUnauthorized());
        Employee b = user(Employee.Role.CASHIER); MockHttpSession sb = SessionLogin.login(mvc, b.getUsername(), PW);
        b.setPassword(encoder.encode("Another-pass-1")); employees.saveAndFlush(b); em.clear();
        mvc.perform(get("/api/auth/me").session(sb)).andExpect(status().isUnauthorized());
        Employee c = user(Employee.Role.CASHIER); MockHttpSession sc = SessionLogin.login(mvc, c.getUsername(), PW);
        c.setRole(Employee.Role.BARISTA); employees.saveAndFlush(c); em.clear();
        mvc.perform(get("/api/auth/me").session(sc)).andExpect(status().isUnauthorized());
    }

    @Test void repeatedFailuresAreThrottled() throws Exception {
        Employee e = user(Employee.Role.CASHIER);
        for (int i = 0; i < 5; i++) SessionLogin.attempt(mvc, e.getUsername(), "bad" + i).andExpect(status().isUnauthorized());
        SessionLogin.attempt(mvc, e.getUsername(), PW).andExpect(status().isTooManyRequests());
    }
}
