package akasha.inquiry;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;

import static java.nio.charset.StandardCharsets.UTF_8;

record Events(ObjectMapper mapper, OutputStream output) {
    void send(String event, Object data) {
        try {
            write("event: " + event + "\ndata: " + mapper.writeValueAsString(data) + "\n\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // SSE comments are invisible to the UI. Flush while waiting to detect a closed browser socket.
    void heartbeat() {
        write(":\n\n");
    }

    private void write(String frame) {
        try {
            output.write(frame.getBytes(UTF_8));
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
