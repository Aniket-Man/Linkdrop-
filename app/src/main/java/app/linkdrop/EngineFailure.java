package app.linkdrop;

import java.util.Locale;

/** Safe, fixed messages: never surface signed URLs, headers or account data. */
final class EngineFailure {
    static String describe(String raw) {
        String s=raw.toLowerCase(Locale.ROOT);
        if (s.contains("private video") || s.contains("members-only") || s.contains("members only") || s.contains("age-restricted") || s.contains("confirm your age"))
            return "This video has access restrictions. LinkDrop needs no account, but cannot retrieve restricted formats. (LD-ACCESS)";
        if (s.contains("http error 429") || s.contains("too many requests")) return "YouTube is temporarily limiting requests. New downloads will wait briefly; try again later. No API key is needed. (LD-RATE)";
        if (s.contains("not a bot") || s.contains("confirm you're not a robot") || s.contains("confirm you’re not a bot") || s.contains("captcha") )
            return "YouTube is asking for verification. LinkDrop does not require an API key or login, but cannot complete this request. Try later or use the official app. (LD-VERIFY)";
        if (s.contains("sign in") || s.contains("sign-in") || s.contains("login required"))
            return "YouTube requires authentication for this request. LinkDrop has no account requirement. (LD-AUTH)";
        if (s.contains("challenge solving failed") || s.contains("no supported javascript runtime") || s.contains("javascript runtime") || s.contains("ejs") || s.contains("quickjs") || s.contains("signature extraction failed") || s.contains("nsig extraction failed"))
            return "The local JavaScript extraction engine could not process this video. (LD-RUNTIME)";
        if (s.contains("requested format is not available") || s.contains("no video formats found"))
            return "No supported format was returned. Look up the link again. (LD-FORMAT)";
        if (s.contains("403")) return "YouTube declined the media request (HTTP 403). Try later or check a different permitted link. (LD-HTTP)";
        if (s.contains("timed out") || s.contains("unreachable") || s.contains("name resolution") || s.contains("getaddrinfo") || s.contains("connection reset") || s.contains("temporary failure"))
            return "Could not reach YouTube. Check your connection and try again. (LD-NETWORK)";
        if (s.contains("certificate verify failed") || s.contains("ssl:") || s.contains("sslerror"))
            return "The secure connection to YouTube failed. Check your device date and network. (LD-TLS)";
        if (s.contains("video unavailable") || s.contains("has been removed")) return "YouTube reports that this video is unavailable. (LD-UNAVAILABLE)";
        return "The local extraction engine stopped unexpectedly. (LD-ENGINE)";
    }
    private EngineFailure() {}
}
