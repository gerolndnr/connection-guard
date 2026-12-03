package com.github.gerolndnr.connectionguard.core.update;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UpdateWordingTest {
    @Test void aProblemReadsAsAClauseInsideTheReply() {
        assertEquals("Release list unavailable", Updates.sentence("Release list unavailable."));
        assertEquals("Signature invalid", Updates.sentence(" §cSignature invalid.. "));
        assertEquals("", Updates.sentence(null));
    }
}
