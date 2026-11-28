package litebans.api;

/**
 * Compile-time stand-in for the LiteBans API (MIT, gitlab.com/ruany/LiteBansAPI): names and signatures only. Never
 * packaged; at runtime the class comes from the installed LiteBans plugin.
 */
public abstract class Events {
    public static Events get() { throw new UnsupportedOperationException(); }
    public abstract void register(Listener listener);
    public abstract void unregister(Listener listener);
    public static class Listener {
        public void entryAdded(Entry entry) { }
        public void entryRemoved(Entry entry) { }
    }
}
