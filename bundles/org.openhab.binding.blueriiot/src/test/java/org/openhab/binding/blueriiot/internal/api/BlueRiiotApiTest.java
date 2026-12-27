/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.blueriiot.internal.api;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.blueriiot.internal.model.AccountData;
import org.openhab.binding.blueriiot.internal.model.DeviceData;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests the HTTP communication of {@link BlueRiiotApi} with a real Jetty client against a local server. All data is
 * invented.
 *
 * @author Simon Scherer - Initial contribution
 */
@NonNullByDefault
public class BlueRiiotApiTest {

    private static final String SERIAL = "0A1B2C3D";

    private final HttpClient http = new HttpClient();
    private final HttpServer server;
    private final AtomicInteger logins = new AtomicInteger();
    private final AtomicInteger poolRequests = new AtomicInteger();
    private final List<String> loginBodies = new CopyOnWriteArrayList<>();
    private final List<String> authorization = new CopyOnWriteArrayList<>();
    private final List<String> released = new CopyOnWriteArrayList<>();

    private volatile int loginStatus = 200;
    private volatile int rejectedPoolRequests = 0;
    private volatile int poolStatus = 200;
    private volatile String poolBody;

    public BlueRiiotApiTest() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        poolBody = resource("swimming_pool.json");
    }

    @BeforeEach
    public void setUp() throws Exception {
        String login = resource("login.json");
        server.createContext("/prod/user/login", e -> {
            logins.incrementAndGet();
            loginBodies.add(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            answer(e, loginStatus, loginStatus == 200 ? login : "{}");
        });
        server.createContext("/prod/swimming_pool", e -> {
            authorization.add(String.valueOf(e.getRequestHeaders().getFirst("Authorization")));
            if (poolRequests.incrementAndGet() <= rejectedPoolRequests) {
                answer(e, 401, "{}");
            } else {
                answer(e, poolStatus, poolBody);
            }
        });
        String devices = resource("pool_blue.json");
        server.createContext("/prod/swimming_pool/pool-1/blue", e -> answer(e, 200, devices));
        String measurements = resource("last_measurements.json");
        server.createContext("/prod/swimming_pool/pool-1/blue/" + SERIAL, e -> answer(e, 200, measurements));
        String device = resource("blue.json");
        server.createContext("/prod/blue/" + SERIAL, e -> {
            if ("POST".equals(e.getRequestMethod())) {
                released.add(e.getRequestURI().getPath());
                answer(e, 200, "{\"message\":\"done\"}");
            } else {
                answer(e, 200, device);
            }
        });
        server.start();
        http.start();
    }

    @AfterEach
    public void tearDown() throws Exception {
        http.stop();
        server.stop(0);
    }

    @Test
    public void whenCloudAnswersThenDevicesAreRead() throws BlueRiiotException {
        AccountData data = api().fetchAll();

        assertEquals("Garden Pool", data.pools().get(0).name());
        DeviceData device = data.device(SERIAL);
        assertNotNull(device);
        assertEquals("Blue Connect Go", device.productName);
        assertEquals(8.2, device.best("ph").orElseThrow().value(), 0.001);
    }

    @Test
    public void whenLoggingInThenCredentialsAreSentAsUtf8AndRequestsAreSigned() throws BlueRiiotException {
        api().fetchAll();

        JsonObject sent = JsonParser.parseString(loginBodies.get(0)).getAsJsonObject();
        assertEquals("user@example.org", sent.get("email").getAsString());
        assertEquals("pässword", sent.get("password").getAsString());
        assertTrue(authorization.get(0).startsWith("AWS4-HMAC-SHA256 Credential=AKIAEXAMPLE/"), authorization.get(0));
    }

    @Test
    public void whenLoginIsRejectedThenItIsAnAuthError() {
        loginStatus = 401;

        BlueRiiotException e = assertThrows(BlueRiiotException.class, () -> api().fetchAll());

        assertTrue(e.isAuthError());
        assertEquals(0, poolRequests.get());
    }

    @Test
    public void whenLoginFailsWithServerErrorThenItIsNoAuthError() {
        loginStatus = 503;

        BlueRiiotException e = assertThrows(BlueRiiotException.class, () -> api().fetchAll());

        assertFalse(e.isAuthError());
    }

    @Test
    public void whenSessionIsExpiredThenLoginIsRepeated() throws BlueRiiotException {
        rejectedPoolRequests = 1;

        AccountData data = api().fetchAll();

        assertNotNull(data.device(SERIAL));
        assertEquals(2, logins.get());
    }

    @Test
    public void whenRequestIsRejectedAfterNewLoginThenItIsNoAuthError() {
        rejectedPoolRequests = Integer.MAX_VALUE;

        BlueRiiotException e = assertThrows(BlueRiiotException.class, () -> api().fetchAll());

        assertFalse(e.isAuthError());
        assertEquals(2, logins.get());
    }

    @Test
    public void whenServerReportsErrorThenItIsNoAuthError() {
        poolStatus = 500;

        BlueRiiotException e = assertThrows(BlueRiiotException.class, () -> api().fetchAll());

        assertFalse(e.isAuthError());
    }

    @Test
    public void whenResponseIsNoJsonThenItIsNoAuthError() {
        poolBody = "<html>maintenance</html>";

        BlueRiiotException e = assertThrows(BlueRiiotException.class, () -> api().fetchAll());

        assertFalse(e.isAuthError());
    }

    @Test
    public void whenAccountHasNoPoolsThenResultIsEmpty() throws BlueRiiotException {
        poolBody = "{\"data\":[]}";

        assertTrue(api().fetchAll().allDevices().isEmpty());
    }

    @Test
    public void whenResponseIsLargeThenItIsRead() throws BlueRiiotException {
        poolBody = "{\"filler\":\"" + "x".repeat(1024 * 1024) + "\",\"data\":[]}";

        assertTrue(api().fetchAll().pools().isEmpty());
    }

    @Test
    public void whenServerIsUnreachableThenItIsNoAuthError() {
        BlueRiiotApi api = api();
        server.stop(0);

        BlueRiiotException e = assertThrows(BlueRiiotException.class, api::fetchAll);

        assertFalse(e.isAuthError());
    }

    @Test
    public void whenMeasurementIsFetchedThenCloudIsAskedForTheDevice() throws BlueRiiotException {
        assertEquals("done", api().releaseLastUnprocessedEvent(SERIAL));

        assertEquals(List.of("/prod/blue/" + SERIAL + "/releaseLastUnprocessedEvent"), released);
    }

    private BlueRiiotApi api() {
        String base = "http://" + server.getAddress().getAddress().getHostAddress() + ":"
                + server.getAddress().getPort() + "/prod/";
        return new BlueRiiotApi(http, base, "user@example.org", "pässword", "en");
    }

    /** Like the cloud: no WWW-Authenticate header with 401. */
    private static void answer(HttpExchange exchange, int status, String text) throws IOException {
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = BlueRiiotApiTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("Missing resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
