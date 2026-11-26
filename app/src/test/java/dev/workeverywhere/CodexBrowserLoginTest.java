package dev.workeverywhere;

import java.io.*;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class CodexBrowserLoginTest {
    private final StringWriter sent = new StringWriter();
    private final List<URI> pages = new ArrayList<>();
    private static final String INIT = "{\"id\":1,\"result\":{}}\n";
    private static final String NO_ACCOUNT = "{\"id\":2,\"result\":{\"account\":null}}\n";
    private static final String LOGIN = "{\"id\":3,\"result\":{\"loginId\":\"ours\",\"authUrl\":\"https://auth.openai.com/oauth/authorize?state=test\"}}\n";

    private void exchange(String messages) throws Exception {
        CodexBrowserLogin.exchange(new BufferedReader(new StringReader(messages)), sent, pages::add);
    }

    @Test public void signedInAccountSkipsTheBrowser() throws Exception {
        exchange(INIT + "{\"id\":2,\"result\":{\"account\":{\"type\":\"chatgpt\"}}}");
        assertTrue(pages.isEmpty());
        assertFalse(sent.toString().contains("account/login/start"));
    }

    @Test public void browserLoginWaitsForItsOwnCompletion() throws Exception {
        exchange(INIT + NO_ACCOUNT + LOGIN +
            "{\"method\":\"account/login/completed\",\"params\":{\"loginId\":\"other\",\"success\":false}}\n" +
            "{\"method\":\"account/login/completed\",\"params\":{\"loginId\":\"ours\",\"success\":true}}");
        assertEquals(1, pages.size());
        assertEquals("auth.openai.com", pages.get(0).getHost());
        assertTrue(sent.toString().contains("\"type\":\"chatgpt\""));
        assertFalse(sent.toString().contains("DeviceCode"));
    }

    @Test public void refusedLoginDoesNotStartAgent() {
        assertThrows(IOException.class, () -> exchange(INIT + NO_ACCOUNT + LOGIN +
            "{\"method\":\"account/login/completed\",\"params\":{\"loginId\":\"ours\",\"success\":false}}"));
    }

    @Test public void unexpectedOriginIsNeverOpened() {
        assertThrows(IOException.class, () -> exchange(INIT + NO_ACCOUNT + LOGIN.replace("auth.openai.com", "example.org")));
        assertTrue(pages.isEmpty());
    }
}
