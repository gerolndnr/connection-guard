package com.github.gerolndnr.connectionguard.core.messages;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

/**
 * Selected files stay inside translation/, are bounded and never symlinks. A bundled language's file is rewritten
 * only when it still holds default texts of an earlier release: then it gets the current texts, with every text the
 * operator wrote kept as it is (the previous file stays as .bak when it had any).
 */
public final class LanguageFiles {
    private LanguageFiles() { }
    public interface Parser<T> {
        T parse(Path file) throws Exception;
        Object value(T document,String key);
    }
    public static final class Loaded<T> {
        public final Path file; public final T document; public final MessageCatalog messages;
        private Loaded(Path file,T document,MessageCatalog messages) { this.file=file;this.document=document;this.messages=messages; }
    }
    public static String selection(Object raw) {
        if(raw==null)return "en";
        if(!(raw instanceof String) || !((String)raw).matches("[A-Za-z][A-Za-z0-9_-]{0,31}"))throw invalid();
        return (String)raw;
    }
    public static <T> Loaded<T> load(Path directory,Object raw,Parser<T> parser) {
        String selected=selection(raw); Path root=directory.toAbsolutePath().normalize(), folder=root.resolve("translation");
        Path file=folder.resolve(selected+".yml");
        try {
            if(Files.isSymbolicLink(root) || Files.isSymbolicLink(folder) || Files.isSymbolicLink(file))throw new IOException();
            Files.createDirectories(folder);
            if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS)) {
                String bundled=selected.toLowerCase(Locale.ROOT);
                if(!bundled.equals("de") && !bundled.equals("es"))bundled="en";
                byte[] bytes;
                try(InputStream source=LanguageFiles.class.getResourceAsStream("/translation/"+bundled+".yml")) {
                    if(source==null)throw new IOException(); ByteArrayOutputStream out=new ByteArrayOutputStream(); byte[] block=new byte[4096];int count;
                    while((count=source.read(block))!=-1) { if(out.size()+count>65536)throw new IOException(); out.write(block,0,count); } bytes=out.toByteArray();
                }
                try { Files.write(file,bytes,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
                    try { Files.setPosixFilePermissions(file,PosixFilePermissions.fromString("rw-------")); } catch(UnsupportedOperationException ignored) { }
                } catch(FileAlreadyExistsException concurrent) { /* Validate the file created by the other loader. */ }
            }
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file) || Files.size(file)>65536)throw new IOException();
            T parsed=parser.parse(file);
            String note=null;
            Upgrade upgrade=upgrade(selected,parsed,parser);
            if(upgrade!=null) {
                try { note=upgrade.write(folder,file,selected); parsed=parser.parse(file); }
                catch(IOException unwritable) { /* The texts still follow the new defaults; only the file keeps the old ones. */ }
            }
            final T document=parsed;
            MessageCatalog messages=MessageCatalog.read(selected,key->parser.value(document,key));
            if(note!=null) {
                String text=upgrade.own==0?messages.text("startup.messages-updated","translation/"+selected+".yml")
                        :messages.text("startup.messages-kept","translation/"+selected+".yml",upgrade.own,"translation/"+selected+".yml.bak");
                java.util.logging.Logger logger=com.github.gerolndnr.connectionguard.core.ConnectionGuard.getLogger();
                if(logger!=null) com.github.gerolndnr.connectionguard.core.config.UpgradeNotices.show(logger,text);
                else com.github.gerolndnr.connectionguard.core.startup.StartupConsole.upgradeNote(text);
            }
            return new Loaded<>(file,document,messages);
        } catch(MessageCatalog.InvalidMessage named) { throw named; /* Names only our own key; values stay redacted. */ }
        catch(Exception failure) { throw invalid(); }
    }
    /** What an outdated file of a bundled language becomes: the current template with the operator's own texts. */
    static final class Upgrade {
        final String text; final int own; final boolean backup;
        Upgrade(String text,int own,boolean backup) { this.text=text; this.own=own; this.backup=backup; }
        /** Replaces the file in one step; returns a marker that a note is due. */
        String write(Path folder,Path file,String selected) throws IOException {
            if(backup) Files.copy(file,folder.resolve(selected+".yml.bak"),StandardCopyOption.REPLACE_EXISTING,LinkOption.NOFOLLOW_LINKS);
            Path temporary=Files.createTempFile(folder,"."+selected,".yml.tmp");
            try {
                Files.write(temporary,text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                try { Files.setPosixFilePermissions(temporary,PosixFilePermissions.fromString("rw-------")); } catch(UnsupportedOperationException ignored) { }
                try { Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE); }
                catch(AtomicMoveNotSupportedException plain) { Files.move(temporary,file,StandardCopyOption.REPLACE_EXISTING); }
            } finally { Files.deleteIfExists(temporary); }
            return "upgraded";
        }
    }

    /**
     * Null unless the file is a bundled language's file that still holds default texts of an earlier release and
     * every text the operator wrote has a place in the current template.
     */
    static <T> Upgrade upgrade(String selected,T document,Parser<T> parser) {
        String language=selected.toLowerCase(Locale.ROOT);
        if(!language.equals("en") && !language.equals("de") && !language.equals("es"))return null;
        MessageCatalog defaults=MessageCatalog.defaults(language);
        Set<String> keys=new TreeSet<>(defaults.keys()); keys.addAll(MessageHistory.keys(language));
        Map<String,String> own=new LinkedHashMap<>(); int stale=0; boolean dropped=false;
        for(String key:keys) {
            Object value=parser.value(document,key);
            if(value==null)continue;
            boolean current=defaults.keys().contains(key);
            if(current && value.equals(defaults.getString(key)))continue;
            if(MessageHistory.released(language,key,value)) { stale++; continue; }
            if(!current) { dropped|=value instanceof String || value instanceof List; continue; } // own text for a key that no longer exists
            if(!(value instanceof String))return null; // validation names it; never "repair" a file silently
            own.put(key,(String)value);
        }
        if(stale==0)return null;
        String template=template(language);
        if(template==null)return null;
        Set<String> placed=new HashSet<>();
        String text=Template.fill(template,own,placed);
        if(!placed.containsAll(own.keySet()))return null;
        return new Upgrade(text,own.size(),!own.isEmpty() || dropped);
    }

    private static String template(String language) {
        try(InputStream source=LanguageFiles.class.getResourceAsStream("/translation/"+language+".yml")) {
            if(source==null)return null;
            ByteArrayOutputStream out=new ByteArrayOutputStream(); byte[] block=new byte[4096]; int count;
            while((count=source.read(block))!=-1) { if(out.size()+count>65536)return null; out.write(block,0,count); }
            return new String(out.toByteArray(),java.nio.charset.StandardCharsets.UTF_8);
        } catch(IOException unreadable) { return null; }
    }

    /** The bundled templates: one key per line, nested by two spaces, every text double-quoted (ci/messages.py). */
    static final class Template {
        private static final java.util.regex.Pattern LINE=java.util.regex.Pattern.compile("^( *)([A-Za-z0-9_-]+):( \"(?:[^\"\\\\]|\\\\.)*\")?$");
        private Template() { }
        static String fill(String template,Map<String,String> own,Set<String> placed) {
            StringBuilder out=new StringBuilder(template.length()+1024);
            List<String> path=new ArrayList<>();
            for(String line:template.split("\n",-1)) {
                java.util.regex.Matcher match=LINE.matcher(line);
                if(match.matches()) {
                    int depth=match.group(1).length()/2;
                    while(path.size()>depth)path.remove(path.size()-1);
                    if(match.group(3)==null) path.add(match.group(2));
                    else {
                        String key=(path.isEmpty()?"":String.join(".",path)+".")+match.group(2);
                        if(own.containsKey(key)) { line=match.group(1)+match.group(2)+": "+quote(own.get(key)); placed.add(key); }
                    }
                }
                out.append(line).append('\n');
            }
            out.setLength(out.length()-1);
            return out.toString();
        }
        static String quote(String value) {
            StringBuilder out=new StringBuilder(value.length()+2).append('"');
            for(int i=0;i<value.length();i++) {
                char c=value.charAt(i);
                if(c=='\\')out.append("\\\\"); else if(c=='"')out.append("\\\"");
                else if(c=='\n')out.append("\\n"); else if(c=='\t')out.append("\\t");
                else if(c<0x20 || c=='\u2028' || c=='\u2029' || c=='\u0085')out.append(String.format("\\u%04x",(int)c));
                else out.append(c);
            }
            return out.append('"').toString();
        }
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("message-language or its file in translation/ can't be used (missing name, link, over 64 KiB or not valid YAML); the current settings stay active."); }
}
