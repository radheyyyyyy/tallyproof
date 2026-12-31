package com.tallyproof.web.service;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class EmailLayoutTest {
    @Test
    void escapesWhatUsersType() {
        String html = EmailLayout.page("t", "p", EmailLayout.para(EmailLayout.esc("<script>alert(1)</script> & \"q\"")), "f", "https://tickfig.devs.surf");
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; &quot;q&quot;"));
    }

    @Test
    void logoAndFooterLinkOnlyForARealSiteAddress() {
        String live = EmailLayout.page("t", "p", "b", "f", "https://tickfig.devs.surf/");
        assertTrue(live.contains("src=\"https://tickfig.devs.surf/brand/icon-180.png\""));
        assertTrue(live.contains(">tickfig.devs.surf</a>"));
        String local = EmailLayout.page("t", "p", "b", "f", "http://localhost:8080");
        assertFalse(local.contains("<img"));
    }

    @Test
    void buttonWorksInOutlookAndKeepsTheLink() {
        String b = EmailLayout.button("https://x.example/signin.html#abc&d", "Sign in", EmailLayout.INK);
        assertTrue(b.contains("bgcolor=\"#0B1F3A\""));
        assertTrue(b.contains("href=\"https://x.example/signin.html#abc&amp;d\""));
    }

    @Test
    void statsNameEachCountInWords() {
        String s = EmailLayout.stats(1, 2, 0);
        assertTrue(s.contains("figure matches") && s.contains("figures are wrong") && s.contains("couldn&#39;t be checked"));
    }

    /** writes the two emails as files, to look at them (mvn test -Dtickfig.emailPreview=/some/folder) */
    @Test
    void writesPreviewsWhenAsked() throws Exception {
        String dir = System.getProperty("tickfig.emailPreview");
        if (dir == null) return;
        String base = "https://tickfig.devs.surf";
        Files.writeString(Path.of(dir, "email-signin.html"), EmailLayout.page("Your Tickfig sign-in code", "482 913 is your sign-in code.",
                EmailLayout.heading("Your sign-in code") + EmailLayout.para("Type this code on the page where you asked for it.")
                        + EmailLayout.code("482 913") + EmailLayout.para("It works once and ends in 15 minutes. Or sign in with one press:")
                        + EmailLayout.button(base + "/signin.html#preview", "Sign in to Tickfig", EmailLayout.INK),
                "If you didn't ask to sign in, you can ignore this email. Nobody can sign in without the code.", base));
        Files.writeString(Path.of(dir, "email-ready.html"), EmailLayout.page("Your Tickfig check is ready", "9 match, 2 wrong, 1 couldn't be checked.",
                EmailLayout.heading("Your check found 2 wrong figures") + EmailLayout.para("The check of <b style=\"color:#0B1F3A\">Q3 board update.pdf</b> has finished.")
                        + EmailLayout.stats(9, 2, 1) + EmailLayout.button(base + "/app.html#preview", "See the wrong figures", EmailLayout.PENCIL),
                "You asked for this email when you sent the check, and each check sends at most one. The link needs you to be signed in.", base));
    }
}
