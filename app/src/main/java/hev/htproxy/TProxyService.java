package hev.htproxy;

/** JNI-обёртка для hev-socks5-tunnel (tun2socks). Имя пакета/класса зашито в нативной библиотеке. */
public class TProxyService {
    static {
        System.loadLibrary("hev-socks5-tunnel");
    }

    public static native boolean TProxyStartService(String configPath, int fd);
    public static native boolean TProxyStopService();
    public static native boolean TProxyIsRunning();
    public static native long[] TProxyGetStats();
}
