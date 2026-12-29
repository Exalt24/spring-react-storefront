package dev.dacruz.storefront.age;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.time.Instant;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

import dev.dacruz.storefront.support.PostgresIntegrationTest;
import jakarta.servlet.http.Cookie;

/**
 * The whole age-verification path over HTTP against a stand-in AgeVerif server:
 * what gets in, what stays locked, and that every failure leaves it locked.
 */
@AutoConfigureMockMvc
class AgeVerificationIT extends PostgresIntegrationTest {

    private static final String REDIRECT_URI = "http://localhost:5173/api/age/callback";
    private static final AgeVerifStandIn AGEVERIF = startStandIn();

    private static AgeVerifStandIn startStandIn() {
        try {
            return new AgeVerifStandIn(0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void ageVerif(DynamicPropertyRegistry registry) {
        registry.add("storefront.ageverif.client-id", () -> AgeVerifStandIn.CLIENT_ID);
        registry.add("storefront.ageverif.client-secret", () -> AgeVerifStandIn.CLIENT_SECRET);
        registry.add("storefront.ageverif.redirect-uri", () -> REDIRECT_URI);
        registry.add("storefront.ageverif.authorize-url", () -> AGEVERIF.url("/v1/oauth2/checker"));
        registry.add("storefront.ageverif.token-url", () -> AGEVERIF.url("/v1/oauth2/token"));
        registry.add("storefront.ageverif.resources-url", () -> AGEVERIF.url("/v1/oauth2/resources"));
        registry.add("storefront.ageverif.cookie-secret", () -> "test-cookie-secret-of-at-least-32-chars");
        registry.add("storefront.media.root", () -> "src/test/resources/media");
    }

    @Autowired
    MockMvc mvc;

    @BeforeEach
    void healthyAgain() {
        AGEVERIF.tokenStatus = 200;
        AGEVERIF.resourcesStatus = 200;
    }

    private static long inAnHour() {
        return Instant.now().getEpochSecond() + 3600;
    }

    /** A browser that has pressed the button: its state cookie and the state AgeVerif was sent. */
    private record Started(Cookie stateCookie, String state, String location) {
    }

    private Started start() throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/api/age/start"))
                .andExpect(status().isFound())
                .andReturn().getResponse();
        String location = response.getRedirectedUrl();
        String state = UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("state");
        return new Started(response.getCookie("age_state"), state, location);
    }

    private MockHttpServletResponse comeBack(Started started, String code) throws Exception {
        return mvc.perform(get("/api/age/callback")
                .param("code", code)
                .param("state", started.state())
                .cookie(started.stateCookie()))
                .andExpect(status().isFound())
                .andReturn().getResponse();
    }

    private Cookie verifiedSession(int age) throws Exception {
        Started started = start();
        MockHttpServletResponse response = comeBack(started, AGEVERIF.issueCode(age, inAnHour(), REDIRECT_URI));
        assertThat(response.getRedirectedUrl()).isEqualTo("/age-return.html?age=verified");
        return response.getCookie("age_session");
    }

    private void assertNotVerified(MockHttpServletResponse response, String result) {
        assertThat(response.getRedirectedUrl()).isEqualTo("/age-return.html?age=" + result);
        assertThat(response.getCookie("age_session")).isNull();
    }

    @Test
    void theButtonSendsTheBrowserToAgeVerifWithAStateItWillCheck() throws Exception {
        Started started = start();

        assertThat(started.location()).startsWith(AGEVERIF.url("/v1/oauth2/checker"))
                .contains("response_type=code", "client_id=" + AgeVerifStandIn.CLIENT_ID, "scope=read",
                        "redirect_uri=http%3A%2F%2Flocalhost%3A5173%2Fapi%2Fage%2Fcallback")
                .doesNotContain(AgeVerifStandIn.CLIENT_SECRET);
        assertThat(started.state()).hasSize(32);
        assertThat(started.stateCookie().isHttpOnly()).isTrue();
        assertThat(started.stateCookie().getAttribute("SameSite")).isEqualTo("Lax");
    }

    @Test
    void theRestrictedStreamIsLockedUntilVerified() throws Exception {
        for (String path : new String[] { "master.m3u8", "360p/index.m3u8", "360p/seg000.ts" }) {
            mvc.perform(get("/api/media/CEL-4001/" + path))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("AGE_VERIFICATION_REQUIRED"));
        }
    }

    @Test
    void aVerifiedAdultGetsThePlaylistAndTheSegments() throws Exception {
        Cookie session = verifiedSession(18);
        assertThat(session.isHttpOnly()).isTrue();

        mvc.perform(get("/api/media/CEL-4001/master.m3u8").cookie(session))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.apple.mpegurl"))
                .andExpect(header().string("Cache-Control", "no-store, private"));
        mvc.perform(get("/api/media/CEL-4001/360p/seg000.ts").cookie(session))
                .andExpect(status().isOk())
                .andExpect(content().contentType("video/mp2t"));
        mvc.perform(get("/api/media/CEL-4001/360p/seg000.ts").cookie(session).header("Range", "bytes=0-3"))
                .andExpect(status().isPartialContent())
                .andExpect(content().string("test"));
        mvc.perform(get("/api/age/status").cookie(session))
                .andExpect(jsonPath("$.ageThreshold").value(18))
                .andExpect(jsonPath("$.available").value(true));
    }

    @Test
    void anOpenVideoNeedsNoCheckAndMayBeCached() throws Exception {
        mvc.perform(get("/api/media/AUD-1001/360p/seg000.ts"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "max-age=3600, public"));
    }

    @Test
    void aStateThatDoesNotMatchNeverReachesAgeVerif() throws Exception {
        Started started = start();
        int before = AGEVERIF.tokenCalls.get();
        MockHttpServletResponse response = comeBack(
                new Started(started.stateCookie(), "someone-elses-state", started.location()),
                AGEVERIF.issueCode(18, inAnHour(), REDIRECT_URI));

        assertNotVerified(response, "failed");
        assertThat(AGEVERIF.tokenCalls.get()).isEqualTo(before);
    }

    @Test
    void aCallbackWithoutTheStateCookieIsRefused() throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/api/age/callback")
                .param("code", AGEVERIF.issueCode(18, inAnHour(), REDIRECT_URI))
                .param("state", start().state()))
                .andReturn().getResponse();

        assertNotVerified(response, "failed");
    }

    @Test
    void cancellingAtAgeVerifLeavesItLocked() throws Exception {
        Started started = start();
        MockHttpServletResponse response = mvc.perform(get("/api/age/callback")
                .param("error", "access_denied")
                .param("state", started.state())
                .cookie(started.stateCookie()))
                .andReturn().getResponse();

        assertNotVerified(response, "declined");
    }

    @Test
    void aCodeWorksOnce() throws Exception {
        String code = AGEVERIF.issueCode(18, inAnHour(), REDIRECT_URI);
        assertThat(comeBack(start(), code).getCookie("age_session")).isNotNull();

        assertNotVerified(comeBack(start(), code), "failed");
    }

    @Test
    void anExpiredVerificationIsRefused() throws Exception {
        String code = AGEVERIF.issueCode(18, Instant.now().getEpochSecond() - 5, REDIRECT_URI);

        assertNotVerified(comeBack(start(), code), "failed");
    }

    @Test
    void ageVerifBeingDownNeverOpensTheGate() throws Exception {
        AGEVERIF.tokenStatus = 500;
        assertNotVerified(comeBack(start(), AGEVERIF.issueCode(18, inAnHour(), REDIRECT_URI)), "failed");

        AGEVERIF.tokenStatus = 200;
        AGEVERIF.resourcesStatus = 500;
        assertNotVerified(comeBack(start(), AGEVERIF.issueCode(18, inAnHour(), REDIRECT_URI)), "failed");
    }

    @Test
    void aLowerThresholdDoesNotOpenAnEighteenPlusStream() throws Exception {
        Cookie sixteen = verifiedSession(16);

        mvc.perform(get("/api/media/CEL-4001/master.m3u8").cookie(sixteen))
                .andExpect(status().isForbidden());
    }

    @Test
    void anEditedOrBorrowedCookieIsRefused() throws Exception {
        Cookie session = verifiedSession(18);
        String value = session.getValue();
        Cookie edited = new Cookie("age_session", (value.charAt(0) == 'A' ? 'B' : 'A') + value.substring(1));
        // A state cookie is signed with the same key and must not pass as a session.
        Cookie borrowed = new Cookie("age_session", start().stateCookie().getValue());

        for (Cookie forged : new Cookie[] { edited, borrowed }) {
            mvc.perform(get("/api/media/CEL-4001/master.m3u8").cookie(forged))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void endingTheSessionExpiresTheCookie() throws Exception {
        MockHttpServletResponse response = mvc.perform(delete("/api/age/session"))
                .andExpect(status().isNoContent())
                .andReturn().getResponse();

        assertThat(response.getCookie("age_session").getMaxAge()).isZero();
    }

    @Test
    void onlyVideoFilesInsideTheFolderAreServed() throws Exception {
        for (String path : new String[] { "AUD-1001/notes.txt", "AUD-1001/360p/missing.ts", "KEY-3001/master.m3u8" }) {
            mvc.perform(get("/api/media/" + path)).andExpect(status().isNotFound());
        }
    }

    @Test
    void buyingARestrictedItemNeedsTheSameCheck() throws Exception {
        String token = JsonPath.read(mvc.perform(post("/api/cart"))
                .andReturn().getResponse().getContentAsString(), "$.cartToken");
        String one = "{\"sku\":\"CEL-4001\",\"quantity\":1}";

        mvc.perform(post("/api/cart/{t}/items", token).contentType(MediaType.APPLICATION_JSON).content(one))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AGE_VERIFICATION_REQUIRED"));

        Cookie session = verifiedSession(18);
        mvc.perform(post("/api/cart/{t}/items", token).cookie(session)
                .contentType(MediaType.APPLICATION_JSON).content(one))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuantity").value(1));

        // Without the session: no more of it, but it can still be taken out.
        mvc.perform(patch("/api/cart/{t}/items/CEL-4001", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2}"))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/api/cart/{t}/items/CEL-4001", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(0));
    }
}
