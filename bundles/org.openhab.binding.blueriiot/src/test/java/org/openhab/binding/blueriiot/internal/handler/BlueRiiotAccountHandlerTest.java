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
package org.openhab.binding.blueriiot.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.blueriiot.internal.BlueRiiotBindingConstants;
import org.openhab.binding.blueriiot.internal.api.BlueRiiotApi;
import org.openhab.binding.blueriiot.internal.api.BlueRiiotException;
import org.openhab.binding.blueriiot.internal.model.AccountData;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests the lifecycle of {@link BlueRiiotAccountHandler}. Mockito has no null annotations, hence the suppression.
 *
 * @author Simon Scherer - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public class BlueRiiotAccountHandlerTest {

    private static final long WAIT_SECONDS = 20;
    private static final int WAIT_MS = 20_000;
    private static final Duration FOLLOW_UP = Duration.ofMillis(500);
    private static final AccountData NO_DEVICES = new AccountData(List.of(), Map.of());

    private final Bridge bridge = mock(Bridge.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final BlueRiiotApi api = mock(BlueRiiotApi.class);
    private final Semaphore polls = new Semaphore(0);

    private final BlueRiiotAccountHandler handler = new BlueRiiotAccountHandler(bridge, config -> api,
            List.of(FOLLOW_UP));

    @BeforeEach
    public void setUp() throws Exception {
        when(bridge.getUID()).thenReturn(new ThingUID(BlueRiiotBindingConstants.THING_TYPE_ACCOUNT, "test"));
        when(bridge.getConfiguration())
                .thenReturn(new Configuration(Map.of("email", "user@example.org", "password", "secret")));
        when(bridge.getThings()).thenReturn(List.of());
        when(api.fetchAll()).thenAnswer(i -> {
            polls.release();
            return NO_DEVICES;
        });
        handler.setCallback(callback);
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    @Test
    public void whenPollSucceedsThenBridgeIsOnline() {
        handler.initialize();

        verifyStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    public void whenPasswordIsMissingThenCloudIsNotAsked() throws Exception {
        when(bridge.getConfiguration()).thenReturn(new Configuration(Map.of("email", "user@example.org")));

        handler.initialize();

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR);
        verify(api, never()).fetchAll();
    }

    @Test
    public void whenCloudIsUnreachableThenStatusIsCommunicationError() throws Exception {
        doThrow(new BlueRiiotException("no connection", false)).when(api).fetchAll();

        handler.initialize();

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
    }

    @Test
    public void whenLoginIsRejectedThenStatusIsConfigurationError() throws Exception {
        doThrow(new BlueRiiotException("rejected", true)).when(api).fetchAll();

        handler.initialize();

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR);
    }

    @Test
    public void whenPollFailsUnexpectedlyThenNextPollRecovers() throws Exception {
        doThrow(new IllegalStateException("test")).doReturn(NO_DEVICES).when(api).fetchAll();
        handler.initialize();
        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);

        handler.requestRefresh();

        verifyStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    public void whenMeasurementIsFetchedThenCloudIsPolledAgain() throws Exception {
        handler.initialize();
        assertTrue(polls.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));

        handler.fetchMeasurement("0A1B2C3D");

        assertTrue(polls.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    public void whenDisposedDuringPollThenResultIsIgnored() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        doAnswer(i -> {
            started.countDown();
            awaitInterrupt();
            finished.countDown();
            throw new BlueRiiotException("Interrupted", false);
        }).when(api).fetchAll();
        handler.initialize();
        assertTrue(started.await(WAIT_SECONDS, TimeUnit.SECONDS));

        handler.dispose();

        assertTrue(finished.await(WAIT_SECONDS, TimeUnit.SECONDS));
        verify(callback, after(1000).never()).statusUpdated(eq(bridge),
                argThat(s -> s.getStatus() == ThingStatus.OFFLINE));
    }

    @Test
    public void whenDisposedDuringFetchThenNoFollowUpPollIsScheduled() throws Exception {
        handler.initialize();
        assertTrue(polls.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        when(api.releaseLastUnprocessedEvent(anyString())).thenAnswer(i -> {
            handler.dispose();
            return "done";
        });

        handler.fetchMeasurement("0A1B2C3D");

        assertFalse(polls.tryAcquire(FOLLOW_UP.toMillis() * 4, TimeUnit.MILLISECONDS));
    }

    @Test
    public void whenNotInitializedThenFetchFails() {
        assertThrows(BlueRiiotException.class, () -> handler.fetchMeasurement("0A1B2C3D"));
    }

    private void verifyStatus(ThingStatus status, ThingStatusDetail detail) {
        verify(callback, timeout(WAIT_MS).atLeastOnce()).statusUpdated(eq(bridge),
                argThat(s -> s.getStatus() == status && s.getStatusDetail() == detail));
    }

    private static void awaitInterrupt() {
        try {
            new CountDownLatch(1).await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            // like the HTTP client, which reports the interruption as failed request
        }
    }
}
