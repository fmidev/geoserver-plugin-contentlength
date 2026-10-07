package fi.fmi.geoserver.contentlength;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.geoserver.ows.Request;
import org.geoserver.ows.Response;
import org.geoserver.platform.Operation;
import org.geoserver.platform.Service;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** Exercises the response buffer with a delegate that may only be written once. */
public class ContentLengthResponseTest {
    private static final byte[] PAYLOAD = "hello world".getBytes(StandardCharsets.UTF_8);
    private final Operation operation =
            new Operation("test", new Service("TEST", new Object(), null, List.of("test")), null, new Object[0]);

    private static class Delegate extends Response {
        int writes;
        final byte[] payload;

        Delegate(byte[] payload) {
            super(Object.class);
            this.payload = payload;
        }

        @Override
        public String getMimeType(Object value, Operation operation) {
            return "text/plain";
        }

        @Override
        public void write(Object value, OutputStream output, Operation operation) throws IOException {
            if (++writes != 1) throw new AssertionError("One-shot result serialized twice");
            output.write(payload);
        }
    }

    private Request request() {
        Request request = new Request();
        request.setHttpResponse(new MockHttpServletResponse());
        return request;
    }

    @Test
    public void setContentLengthBuffersPayloadAndReportsItsSize() throws Exception {
        Delegate delegate = new Delegate(PAYLOAD);
        ContentLengthResponse response = new ContentLengthResponse(delegate);
        Object result = new Object();
        assertTrue(response.setContentLength(request(), operation, result, delegate));
        assertArrayEquals(new String[][] {{"Content-Length", "11"}}, response.getHeaders(result, operation));
        assertEquals(1, delegate.writes);
    }

    @Test
    public void writeAfterSetContentLengthReusesBufferedBytesInsteadOfWritingTwice() throws Exception {
        Delegate delegate = new Delegate(PAYLOAD);
        ContentLengthResponse response = new ContentLengthResponse(delegate);
        Object result = new Object();
        response.setContentLength(request(), operation, result, delegate);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.write(result, output, operation);
        assertArrayEquals(PAYLOAD, output.toByteArray());
        assertEquals(1, delegate.writes);
    }

    @Test
    public void setContentLengthDoesNothingWhenHeaderAlreadyPresent() throws Exception {
        Delegate delegate = new Delegate(PAYLOAD);
        ContentLengthResponse response = new ContentLengthResponse(delegate);
        Request request = request();
        request.getHttpResponse().setHeader("Content-Length", "11");
        assertFalse(response.setContentLength(request, operation, new Object(), delegate));
        assertEquals(0, delegate.writes);
    }

    @Test
    public void emptyPayloadHasZeroLengthAndIsStillWrittenOnlyOnce() throws Exception {
        Delegate delegate = new Delegate(new byte[0]);
        ContentLengthResponse response = new ContentLengthResponse(delegate);
        Object result = new Object();
        assertTrue(response.setContentLength(request(), operation, result, delegate));
        assertArrayEquals(new String[][] {{"Content-Length", "0"}}, response.getHeaders(result, operation));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.write(result, output, operation);
        assertEquals(0, output.size());
        assertEquals(1, delegate.writes);
    }
}
