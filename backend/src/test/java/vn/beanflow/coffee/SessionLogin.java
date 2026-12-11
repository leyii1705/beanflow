package vn.beanflow.coffee;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Test helper for the server-side session login (POST /api/auth/login). */
public final class SessionLogin {
    private SessionLogin() {}

    public static ResultActions attempt(MockMvc mvc, String username, String password) throws Exception {
        String body = "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
        return mvc.perform(post("/api/auth/login").header("X-BeanFlow-Request", "1")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** Logs in and returns the authenticated session; fails the test when the login is rejected. */
    public static MockHttpSession login(MockMvc mvc, String username, String password) throws Exception {
        var result = attempt(mvc, username, password).andReturn();
        if (result.getResponse().getStatus() != 200) throw new AssertionError("login failed: HTTP " + result.getResponse().getStatus());
        return (MockHttpSession) result.getRequest().getSession(false);
    }
}
