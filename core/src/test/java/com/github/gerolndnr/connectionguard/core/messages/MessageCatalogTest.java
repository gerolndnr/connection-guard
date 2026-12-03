package com.github.gerolndnr.connectionguard.core.messages;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MessageCatalogTest {
    @Test void allBuiltinsHaveTheSameCompleteSchemaAndReadableUnicode() {
        MessageCatalog en=MessageCatalog.defaults("en"),de=MessageCatalog.defaults("de"),es=MessageCatalog.defaults("es");
        assertEquals(en.keys(),de.keys());assertEquals(en.keys(),es.keys());assertTrue(en.keys().size()>=86);
        assertTrue(de.getString("messages.access-denied").contains("Regel dieses Servers"));
        assertTrue(es.getString("messages.access-denied").contains("regla de este servidor"));
        assertEquals("Befehle",de.getString("help.title"));assertEquals("Comandos",es.getString("help.title"));
        for(String key:en.keys())assertTrue(en.getString(key).length()>0,key);
    }
    @Test void olderPartialOverridesUseTheSelectedLocaleAndCannotMutateTheDraft() {
        MessageCatalog messages=MessageCatalog.read("de",key->key.equals("messages.vpn-block")?"Custom block %NAME%":null);
        assertEquals("Custom block %NAME%",messages.getString("messages.vpn-block"));
        assertEquals(MessageCatalog.defaults("de").getString("messages.geo-block"),messages.getString("messages.geo-block"));
        assertThrows(UnsupportedOperationException.class,()->messages.keys().clear());
    }
    @Test void anUnchangedDefaultOfAnEarlierReleaseFollowsTheCurrentDefault() {
        String released="&7It looks like you are using a &eVPN&7. Please &edisable&7 it!";
        assertTrue(MessageHistory.released("en","messages.vpn-block",released));
        MessageCatalog messages=MessageCatalog.read("en",key->key.equals("messages.vpn-block")?released:null);
        assertEquals(MessageCatalog.defaults("en").getString("messages.vpn-block"),messages.getString("messages.vpn-block"));
        MessageCatalog custom=MessageCatalog.read("en",key->key.equals("messages.vpn-block")?released+" Ask on Discord.":null);
        assertEquals(released+" Ask on Discord.",custom.getString("messages.vpn-block"));
    }
    @Test void invalidOverrideNamesTheKeyButNotTheValue() {
        IllegalArgumentException rejected=assertThrows(MessageCatalog.InvalidMessage.class,()->MessageCatalog.read("en",key->key.equals("command.config-reload")?"Reloaded %SECRET_VALUE%":null));
        assertTrue(rejected.getMessage().contains("command.config-reload"));assertFalse(rejected.getMessage().contains("SECRET_VALUE"));
    }
    @Test void unknownCustomLocaleUsesEnglishDefaultsWithExistingOverrides() {
        MessageCatalog custom=MessageCatalog.read("community-BR",key->key.equals("messages.access-denied")?"Community denial":null);
        assertEquals("community-BR",custom.language());assertEquals("Community denial",custom.getString("messages.access-denied"));
        assertEquals(MessageCatalog.defaults("en").getString("webhook.title-deny"),custom.getString("webhook.title-deny"));
    }
    @Test void substitutionsAreLiteralAndDoNotReinterpretArguments() {
        MessageCatalog de=MessageCatalog.defaults("de");String argument="$1\\path{0}%IP%";
        assertEquals("Keine "+argument+"-Regel passt zu 192.0.2.1.",de.text("ops.rules-missing",argument,"192.0.2.1"));
        assertThrows(IllegalArgumentException.class,()->de.text("ops.rules-missing","only-one"));
        assertEquals(" (selected)",MessageCatalog.defaults("en").getString("webhook.selected"));
    }
    @Test void invalidTypesPlaceholdersUnicodeAndLimitsAreRejectedWithoutEchoingContents() {
        for(Object bad:Arrays.asList(17,Arrays.asList("wrong type"),"",String.join("",Collections.nCopies(2001,"x")),"bad%SECRET%","bad{99}","bad\u0001","bad\u202e","bad\ud800")) {
            IllegalArgumentException error=assertThrows(IllegalArgumentException.class,()->MessageCatalog.read("de",key->key.equals("messages.access-denied")?bad:null));
            assertFalse(error.getMessage().contains("SECRET"));if(!String.valueOf(bad).isEmpty())assertFalse(error.getMessage().contains(String.valueOf(bad)));
        }
        assertThrows(IllegalArgumentException.class,()->MessageCatalog.read("es",key->key.equals("webhook.field.decision")?String.join("",Collections.nCopies(81,"x")):null));
    }
    @Test void knownWarningsTranslateWithoutChangingTechnicalOrThirdPartyFacts() {
        MessageCatalog de=MessageCatalog.defaults("de"),en=MessageCatalog.defaults("en");
        assertEquals(de.getString("ops.warning-0"),de.translate(en.getString("ops.warning-0")));
        assertEquals("fixture=UNKNOWN reason=BUDGET_EXHAUSTED",de.translate("fixture=UNKNOWN reason=BUDGET_EXHAUSTED"));
        assertEquals("third-party text",de.translate("third-party text"));
    }
}
