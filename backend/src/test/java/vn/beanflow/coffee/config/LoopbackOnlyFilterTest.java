package vn.beanflow.coffee.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LoopbackOnlyFilterTest {
    private int status(String remoteAddress) throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/products");
        request.setRemoteAddr(remoteAddress);
        var response = new MockHttpServletResponse();
        new LoopbackOnlyFilter().doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void onlyThisComputerMayUseTheApplication() throws Exception {
        assertEquals(200, status("127.0.0.1"));
        assertEquals(200, status("0:0:0:0:0:0:0:1"));
        assertEquals(403, status("192.168.1.20"));
        assertEquals(403, status("8.8.8.8"));
    }
}
