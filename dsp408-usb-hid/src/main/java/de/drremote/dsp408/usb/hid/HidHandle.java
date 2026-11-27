package de.drremote.dsp408.usb.hid;

import java.io.IOException;

interface HidHandle extends AutoCloseable {
    int read(byte[] report, int timeoutMillis) throws IOException;

    void write(byte[] report) throws IOException;

    @Override
    void close();
}
