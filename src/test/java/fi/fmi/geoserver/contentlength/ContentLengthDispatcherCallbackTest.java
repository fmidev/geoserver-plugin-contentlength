package fi.fmi.geoserver.contentlength;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.geoserver.ows.Request;
import org.geoserver.ows.Response;
import org.geoserver.platform.Operation;
import org.geoserver.platform.Service;
import org.geoserver.platform.ServiceException;
import org.junit.Test;
import org.springframework.context.support.ClassPathXmlApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

public class ContentLengthDispatcherCallbackTest {
    private static final byte[] PAYLOAD = "ää".getBytes(StandardCharsets.UTF_8);
    private final Operation operation =
            new Operation("text", new Service("TEST", new Object(), null, List.of("text")), null, new Object[0]);
    private final ContentLengthDispatcherCallback callback = new ContentLengthDispatcherCallback();

    private static class OneShotResponse extends Response {
        int writes;
        boolean invalidateMetadata;
        IOException failure;
        String[][] headers = {{"X-Test", "value"}};

        OneShotResponse() {
            super(String.class);
        }

        @Override
        public String getMimeType(Object value, Operation operation) {
            checkMetadata();
            return "text/plain";
        }

        @Override
        public String getCharset(Operation operation) {
            checkMetadata();
            return "UTF-8";
        }

        @Override
        public String[][] getHeaders(Object value, Operation operation) {
            checkMetadata();
            return headers;
        }

        @Override
        public String getPreferredDisposition(Object value, Operation operation) {
            checkMetadata();
            return DISPOSITION_ATTACH;
        }

        @Override
        public String getAttachmentFileName(Object value, Operation operation) {
            checkMetadata();
            return "result.txt";
        }

        private void checkMetadata() {
            if (invalidateMetadata && writes > 0) throw new AssertionError("Metadata read after disposal");
        }

        @Override
        public void write(Object value, OutputStream output, Operation operation) throws IOException {
            if (++writes != 1) throw new AssertionError("One-shot response written twice");
            output.write(PAYLOAD);
            if (failure != null) throw failure;
        }
    }

    private Request request() {
        Request request = new Request();
        request.setHttpResponse(new MockHttpServletResponse());
        MockHttpServletRequest http = new MockHttpServletRequest("GET", "/geoserver/wms");
        http.setQueryString("SERVICE=WMS");
        request.setHttpRequest(http);
        return request;
    }

    @Test
    public void callbackBuffersOnceAndPreservesResponseMetadata() throws Exception {
        OneShotResponse delegate = new OneShotResponse();
        delegate.invalidateMetadata = true;
        Response wrapped = callback.responseDispatched(request(), operation, "ää", delegate);
        assertNotNull(wrapped);
        assertEquals("UTF-8", wrapped.getCharset(operation));
        assertEquals("text/plain", wrapped.getMimeType("ää", operation));
        assertEquals(Response.DISPOSITION_ATTACH, wrapped.getPreferredDisposition("ää", operation));
        assertEquals("result.txt", wrapped.getAttachmentFileName("ää", operation));
        assertArrayEquals(
                new String[][] {{"X-Test", "value"}, {"Content-Length", "4"}}, wrapped.getHeaders("ää", operation));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        wrapped.write("ää", output, operation);
        assertArrayEquals(PAYLOAD, output.toByteArray());
        assertEquals(1, delegate.writes);
        assertEquals("4", wrapped.getHeaders("ää", operation)[1][1]);
    }

    @Test
    public void renderingFailurePropagatesOriginalCauseWithoutRetry() {
        OneShotResponse delegate = new OneShotResponse();
        delegate.failure = new IOException("original render failure");
        ServiceException error = assertThrows(
                ServiceException.class, () -> callback.responseDispatched(request(), operation, "ää", delegate));
        assertSame(delegate.failure, error.getCause());
        assertEquals(1, delegate.writes);
    }

    @Test
    public void soapEnvelopeIsNotMeasuredAsPayload() throws Exception {
        Request request = request();
        request.setSOAP(true);
        OneShotResponse delegate = new OneShotResponse();
        assertNull(callback.responseDispatched(request, operation, "ää", delegate));
        assertEquals(0, delegate.writes);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        delegate.write("ää", output, operation);
        assertArrayEquals(PAYLOAD, output.toByteArray());
    }

    @Test
    public void existingHeaderAvoidsPrematureWrite() {
        Request request = request();
        request.getHttpResponse().setHeader("Content-Length", "4");
        OneShotResponse delegate = new OneShotResponse();
        assertNull(callback.responseDispatched(request, operation, "ää", delegate));
        assertEquals(0, delegate.writes);
    }

    @Test
    public void delegateContentLengthIsNotDuplicated() {
        OneShotResponse delegate = new OneShotResponse();
        delegate.headers = new String[][] {{"content-length", "4"}, {"X-Test", "value"}};
        Response wrapped = callback.responseDispatched(request(), operation, "ää", delegate);
        assertArrayEquals(delegate.headers, wrapped.getHeaders("ää", operation));
    }

    @Test
    public void springDiscoversPlugin() {
        try (ClassPathXmlApplicationContext context = new ClassPathXmlApplicationContext("applicationContext.xml")) {
            assertNotNull(context.getBean(ContentLengthDispatcherCallback.class));
        }
    }
}
