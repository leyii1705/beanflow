package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PasswordRecoveryMailpitConfigTest {
    @SuppressWarnings("unchecked")
    private PasswordRecoveryService service(String host, int port, boolean local, boolean auth, boolean tls, boolean required) {
        ObjectProvider<JavaMailSender> provider=mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mock(JavaMailSender.class));
        return new PasswordRecoveryService(mock(JdbcTemplate.class),mock(TransactionTemplate.class),mock(PasswordEncoder.class),
                provider,true,"test-secret-at-least-32-bytes-long","no-reply@example.invalid",host,"","",local,port,auth,tls,required);
    }
    @Test void onlyLoopbackMailpitMayUseUnauthenticatedPlainSmtp() {
        assertDoesNotThrow(()->ReflectionTestUtils.invokeMethod(service("127.0.0.1",1025,true,false,false,false),"requireConfigured"));
        assertThrows(ResponseStatusException.class,()->ReflectionTestUtils.invokeMethod(service("192.168.1.9",1025,true,false,false,false),"requireConfigured"));
        assertThrows(ResponseStatusException.class,()->ReflectionTestUtils.invokeMethod(service("127.0.0.1",25,true,false,false,false),"requireConfigured"));
        assertThrows(ResponseStatusException.class,()->ReflectionTestUtils.invokeMethod(service("127.0.0.1",1025,false,false,false,false),"requireConfigured"));
    }
}
