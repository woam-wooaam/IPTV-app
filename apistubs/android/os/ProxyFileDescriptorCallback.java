package android.os;

import android.system.ErrnoException;

public abstract class ProxyFileDescriptorCallback {
    public long onGetSize() throws ErrnoException { throw new RuntimeException(); }
    public int onRead(long offset, int size, byte[] data) throws ErrnoException { throw new RuntimeException(); }
    public abstract void onRelease();
}
