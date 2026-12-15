package android.content;

// Only loaded in the replay JVM. The SDK's Context constructor throws on the desktop.
public abstract class Context {
    public abstract SharedPreferences getSharedPreferences(String name,int mode);
}
