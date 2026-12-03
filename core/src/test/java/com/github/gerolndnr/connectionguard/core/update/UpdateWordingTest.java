package com.github.gerolndnr.connectionguard.core.update;

import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.file.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.*;

class UpdateWordingTest {
    @Test void aProblemReadsAsAClauseInsideTheReply() {
        assertEquals("Release list unavailable", Updates.sentence("Release list unavailable."));
        assertEquals("Signature invalid", Updates.sentence(" §cSignature invalid.. "));
        assertEquals("", Updates.sentence(null));
    }

    @Test void knownProblemsAreNamedInTheOperatorsLanguageWithoutJavaMessages() {
        assertEquals("github.com answered with HTTP 503", Updates.problem(new UpdateProblem("update.problem.http", "github.com", 503), null));
        assertEquals("the signature of the release list did not verify", Updates.problem(new UpdateProblem("update.problem.signature"), "x"));
        assertEquals("intel.connectionguard.net did not answer in time", Updates.problem(new SocketTimeoutException("Read timed out"), "intel.connectionguard.net"));
        assertEquals("the release host did not answer in time", Updates.problem(new SocketTimeoutException(), null));
        assertEquals("intel.connectionguard.net could not be reached", Updates.problem(new UnknownHostException("intel.connectionguard.net"), "intel.connectionguard.net"));
        assertEquals("example.org could not be reached", Updates.problem(new ConnectException("Connection refused"), "example.org"));
        assertEquals("plugins/update/cg.jar could not be written", Updates.problem(new AccessDeniedException("plugins/update/cg.jar"), null));
        assertEquals("unexpected error (IllegalStateException: Broken)", Updates.problem(new IllegalStateException("Broken."), null));
    }

    @Test void everyProblemAndConsoleTextExistsInEachLanguageAsAClause() {
        for (String language : new String[] {"en", "de", "es"}) {
            MessageCatalog catalog = MessageCatalog.defaults(language);
            for (String key : new String[] {"signature", "list-invalid", "list-older", "host", "http", "too-large", "jar-unknown",
                    "release-host", "timeout", "unreachable", "tls", "file", "other"}) {
                String text = catalog.text("update.problem." + key, "github.com", 503);
                assertFalse(text.isEmpty() || text.endsWith(".") || text.startsWith("update."), language + " " + key + ": " + text);
            }
            for (String key : new String[] {"state-reset", "settings-invalid", "development-host", "unavailable", "replace-failed", "state-unsaved"})
                assertTrue(catalog.text("update.console." + key, "a", "b", "c").endsWith("."), language + " " + key);
        }
        assertEquals("github.com antwortete mit HTTP 503", MessageCatalog.defaults("de").text("update.problem.http", "github.com", 503));
        assertEquals("The download failed (github.com answered with HTTP 404); nothing was changed. Try again later or download it here: https://example.org",
                MessageCatalog.defaults("en").text("update.download-failed",
                        Updates.problem(new UpdateProblem("update.problem.http", "github.com", 404), null), "https://example.org"));
        assertEquals("No se pudo preparar la actualización: no se pudo conectar con github.com. No se cambió nada más.",
                MessageCatalog.defaults("es").text("update.stage-failed", MessageCatalog.defaults("es").text("update.problem.unreachable", "github.com")));
    }
}
