package com.github.gerolndnr.connectionguard.core.messages;

import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.*;

/**
 * Immutable, bounded message draft. Missing operator keys use the selected bundled locale, and so do operator values
 * that are the default text of an earlier release: a text the operator never changed follows the current default.
 */
public final class MessageCatalog {
    private static final Pattern TOKENS = Pattern.compile("%[A-Z][A-Z0-9_]*%|\\{[0-9]+\\}");
    private static final Map<String,Map<String,Object>> BUNDLED = loadBundled();
    private final String language;
    private final Map<String,Object> messages;
    private final Map<String,String> translations;
    private MessageCatalog(String language, Map<String,Object> values) {
        this.language=language; messages=Collections.unmodifiableMap(values);
        Map<String,String> translated=new HashMap<>();
        for(Map.Entry<String,Object> item:BUNDLED.get("en").entrySet())
            if(item.getValue() instanceof String) translated.put((String)item.getValue(),(String)values.get(item.getKey()));
        translations=Collections.unmodifiableMap(translated);
    }
    public static MessageCatalog defaults(String language) { return read(language,key->null); }
    public static MessageCatalog read(String language, Function<String,Object> value) {
        String selected=LanguageFiles.selection(language);
        Map<String,Object> fallback=BUNDLED.getOrDefault(selected.toLowerCase(Locale.ROOT),BUNDLED.get("en"));
        Map<String,Object> result=new LinkedHashMap<>(); int total=0;
        String history=MessageHistory.language(selected);
        for(Map.Entry<String,Object> item:fallback.entrySet()) {
            Object raw=value.apply(item.getKey());
            if(raw==null || MessageHistory.released(history,item.getKey(),raw))raw=item.getValue();
            Object valid;
            try { valid=validate(item.getKey(),raw,BUNDLED.get("en").get(item.getKey())); }
            catch(IllegalArgumentException rejected) { throw new InvalidMessage(item.getKey()); }
            total+=((String)valid).length();
            if(total>65536)throw invalid(); result.put(item.getKey(),valid);
        }
        return new MessageCatalog(selected,result);
    }
    public String language() { return language; }
    public Set<String> keys() { return messages.keySet(); }
    public String getString(String key) {
        Object value=messages.get(key); if(!(value instanceof String))throw new IllegalArgumentException("Unknown message key."); return (String)value;
    }
    /** Replacements are literal, one-pass; argument braces/dollars/backslashes are never interpreted. */
    public String text(String key,Object...args) {
        Matcher matcher=Pattern.compile("\\{([0-9]+)\\}").matcher(getString(key)); StringBuffer out=new StringBuffer();
        while(matcher.find()) { int index=Integer.parseInt(matcher.group(1)); if(index>=args.length)throw invalid();
            matcher.appendReplacement(out,Matcher.quoteReplacement(String.valueOf(args[index]))); }
        matcher.appendTail(out); return out.toString();
    }
    /** Only exact known human text is translated; typed facts and third-party messages are unchanged. */
    public String translate(String english) { return translations.getOrDefault(english,english); }
    private static Object validate(String key,Object raw,Object schema) {
        Set<String> allowed=new HashSet<>();
        tokens((String)schema,allowed);
        // Historical documented player templates may add supported placeholders absent in defaults.
        if(key.startsWith("messages.vpn-"))allowed.addAll(Arrays.asList("%NAME%","%IP%"));
        if(key.startsWith("messages.geo-"))allowed.addAll(Arrays.asList("%NAME%","%IP%","%COUNTRY%","%CITY%","%ISP%"));
        if(key.equals("messages.vpn-webhook") || key.equals("messages.geo-webhook"))
            allowed.addAll(Arrays.asList("%UUID%","%IS_VPN%","%LOCATION%","%COUNTRY%","%CITY%","%ISP%","%TIME%"));
        if(!(raw instanceof String))throw invalid();
        validateText(key,(String)raw,allowed);
        return raw;
    }
    private static void tokens(String value,Set<String> tokens) { Matcher matcher=TOKENS.matcher(value); while(matcher.find())tokens.add(matcher.group()); }
    private static void validateText(String key,String text,Set<String> allowed) {
        int limit=key.startsWith("webhook.field.")?80:key.equals("webhook.footer")?220:key.startsWith("webhook.")?512:2000;
        if(text.isEmpty() || text.length()>limit)throw invalid();
        for(int i=0;i<text.length();) { char first=text.charAt(i); int point=text.codePointAt(i);
            if(Character.isSurrogate(first) && (point<=0xffff) || Character.getType(point)==Character.FORMAT
                    || Character.isISOControl(point) && point!='\n' && point!='\t')throw invalid(); i+=Character.charCount(point); }
        Set<String> actual=new HashSet<>(); tokens(text,actual); if(!allowed.containsAll(actual))throw invalid();
    }
    /** A selected message file whose value for one bundled key is unusable (wrong type, length or placeholder). */
    public static final class InvalidMessage extends IllegalArgumentException {
        InvalidMessage(String key) { super("The text "+key+" in the message file can't be used: it is empty, too long, not text, or uses a placeholder its default doesn't have. The current messages stay active."); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("The message file can't be used; the current messages stay active."); }
    private static Map<String,Map<String,Object>> loadBundled() {
        Map<String,Map<String,Object>> all=new LinkedHashMap<>();
        for(String locale:Arrays.asList("en","de","es")) {
            Properties source=new Properties();
            try(InputStream stream=MessageCatalog.class.getResourceAsStream("/translation/catalog/"+locale+".properties")) {
                if(stream==null)throw new IOException();
                source.load(new InputStreamReader(stream,StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)));
            } catch(IOException failure) { throw new IllegalStateException("Bundled messages unavailable."); }
            Map<String,Object> values=new TreeMap<>();
            for(String key:source.stringPropertyNames()) values.put(key,source.getProperty(key));
            if(!all.isEmpty() && !all.get("en").keySet().equals(values.keySet()))throw new IllegalStateException("Bundled message schema mismatch.");
            Map<String,Object> english=all.isEmpty()?values:all.get("en");
            for(Map.Entry<String,Object> entry:values.entrySet())validate(entry.getKey(),entry.getValue(),english.get(entry.getKey()));
            all.put(locale,Collections.unmodifiableMap(values));
        }
        return Collections.unmodifiableMap(all);
    }
}
