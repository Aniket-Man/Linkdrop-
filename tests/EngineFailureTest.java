package app.linkdrop;
public final class EngineFailureTest {
    public static void main(String[] args) {
        check("Sign in to confirm you’re not a bot", "LD-VERIFY");
        check("Sign in to confirm your age", "LD-ACCESS");
        check("Sign in required", "LD-AUTH");
        check("WARNING: No supported JavaScript runtime could be found", "LD-RUNTIME");
        check("ERROR: HTTP Error 429: Too Many Requests", "LD-RATE");
        if(EngineFailure.describe("HTTP Error 429").contains("wait briefly"))throw new AssertionError("Obsolete automatic wait message");
        check("ERROR: HTTP Error 403: Forbidden", "LD-HTTP");
        check("Connection timed out", "LD-NETWORK");
        check("Requested format is not available", "LD-FORMAT");
        check("certificate verify failed", "LD-TLS");
        check("unexpected https://example.invalid/?token=secret", "LD-ENGINE");
        System.out.println("10 error classification tests passed");
    }
    static void check(String raw, String expected) {
        String result=EngineFailure.describe(raw);
        if(!result.contains(expected) || result.contains("token=secret")) throw new AssertionError(result);
    }
}
