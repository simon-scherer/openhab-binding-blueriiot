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

import static org.openhab.binding.blueriiot.internal.BlueRiiotBindingConstants.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.blueriiot.internal.api.BlueRiiotApi;
import org.openhab.binding.blueriiot.internal.api.BlueRiiotException;
import org.openhab.binding.blueriiot.internal.config.BlueRiiotAccountConfiguration;
import org.openhab.binding.blueriiot.internal.discovery.BlueRiiotDiscoveryService;
import org.openhab.binding.blueriiot.internal.model.AccountData;
import org.openhab.binding.blueriiot.internal.model.DeviceData;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridge handler for a Blue Riiot account. Polls the cloud and hands the results to the Blue Connect things.
 *
 * @author Simon Scherer - Initial contribution
 */
@NonNullByDefault
public class BlueRiiotAccountHandler extends BaseBridgeHandler {

    private static final int MIN_REFRESH_MINUTES = 5;
    private static final List<Duration> FOLLOW_UP_POLLS = List.of(Duration.ofMinutes(2), Duration.ofMinutes(6));

    /** Creates the API client of an account. */
    @FunctionalInterface
    interface ApiFactory {
        BlueRiiotApi create(BlueRiiotAccountConfiguration config);
    }

    private final Logger logger = LoggerFactory.getLogger(BlueRiiotAccountHandler.class);
    private final ApiFactory apiFactory;
    private final List<Duration> followUpDelays;

    /** Guards the start and stop of the jobs. */
    private final Object jobLock = new Object();
    private final List<ScheduledFuture<?>> followUpPolls = new ArrayList<>();
    private @Nullable ScheduledFuture<?> pollJob;
    private Duration pollInterval = Duration.ofMinutes(MIN_REFRESH_MINUTES);

    /**
     * Client created by initialize and removed by dispose. Work that was started with another client belongs to an
     * earlier configuration and must not have any effect.
     */
    private volatile @Nullable BlueRiiotApi api;
    private volatile @Nullable AccountData lastData;
    private volatile @Nullable BlueRiiotDiscoveryService discoveryService;

    /**
     * Creates the handler of an account bridge.
     *
     * @param bridge the bridge to handle
     * @param httpClient the shared HTTP client of openHAB
     */
    public BlueRiiotAccountHandler(Bridge bridge, HttpClient httpClient) {
        this(bridge,
                config -> new BlueRiiotApi(httpClient, config.email.trim(), config.password, config.language),
                FOLLOW_UP_POLLS);
    }

    /** With another source of clients and other delays of the follow-up polls, for tests. */
    BlueRiiotAccountHandler(Bridge bridge, ApiFactory apiFactory, List<Duration> followUpDelays) {
        super(bridge);
        this.apiFactory = apiFactory;
        this.followUpDelays = followUpDelays;
    }

    @Override
    public void initialize() {
        BlueRiiotAccountConfiguration config = getConfigAs(BlueRiiotAccountConfiguration.class);
        if (config.email.isBlank() || config.password.isBlank()) {
            updateStatus(ThingStatusDetail.OFFLINE.CONFIGURATION_ERROR, "@text/offline.conf-error.credentials-missing");
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        BlueRiiotApi newApi = apiFactory.create(config);
        synchronized (jobLock) {
            api = newApi;
            pollInterval = Duration.ofMinutes(Math.max(MIN_REFRESH_MINUTES, config.refreshInterval));
            startPolling(newApi, Duration.ZERO);
        }
    }

    @Override
    public void dispose() {
        synchronized (jobLock) {
            // first the client, so that a running poll notices that its result is no longer wanted
            api = null;
            ScheduledFuture<?> job = pollJob;
            if (job != null) {
                job.cancel(true);
                pollJob = null;
            }
            followUpPolls.forEach(f -> f.cancel(true));
            followUpPolls.clear();
        }
        lastData = null;
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // the bridge has no channels
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(BlueRiiotDiscoveryService.class);
    }

    @Override
    public void childHandlerInitialized(ThingHandler childHandler, Thing childThing) {
        AccountData data = lastData;
        if (data != null && childHandler instanceof BlueConnectHandler handler) {
            handler.updateFromAccount(data);
        }
    }

    /**
     * Returns the result of the last successful poll.
     *
     * @return the account data, or null before the first successful poll
     */
    public @Nullable AccountData getLastData() {
        return lastData;
    }

    /**
     * Registers the discovery service that is informed after each poll.
     *
     * @param service the discovery service, or null to remove it
     */
    public void setDiscoveryService(@Nullable BlueRiiotDiscoveryService service) {
        this.discoveryService = service;
    }

    /** Triggers an immediate poll. */
    public void requestRefresh() {
        BlueRiiotApi localApi = api;
        if (localApi != null) {
            scheduler.execute(() -> poll(localApi));
        }
    }

    /**
     * Asks the cloud to take over the newest measurement stored by the Blue Extender and polls again shortly
     * afterwards, so the values show up without waiting for the regular interval.
     *
     * @param serial serial number (key) of the Blue Connect device
     * @throws BlueRiiotException if the bridge is not initialized or the request fails
     */
    public void fetchMeasurement(String serial) throws BlueRiiotException {
        BlueRiiotApi localApi = api;
        if (localApi == null) {
            throw new BlueRiiotException("Account not initialized", false);
        }
        String message = localApi.releaseLastUnprocessedEvent(serial);
        logger.debug("Blue Connect {}: newest measurement requested from the Blue Extender ({})", serial, message);
        synchronized (jobLock) {
            if (!isCurrent(localApi)) {
                return;
            }
            followUpPolls.removeIf(ScheduledFuture::isDone);
            for (Duration delay : followUpDelays) {
                followUpPolls
                        .add(scheduler.schedule(() -> poll(localApi), delay.toMillis(), TimeUnit.MILLISECONDS));
            }
        }
    }

    private boolean isCurrent(BlueRiiotApi localApi) {
        return localApi.equals(api);
    }

    /** To be called with {@link #jobLock} held. */
    private void startPolling(BlueRiiotApi localApi, Duration initialDelay) {
        pollJob = scheduler.scheduleWithFixedDelay(() -> poll(localApi), initialDelay.toMillis(),
                pollInterval.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void poll(BlueRiiotApi localApi) {
        if (!isCurrent(localApi)) {
            return;
        }
        try {
            AccountData data = localApi.fetchAll();
            if (isCurrent(localApi)) {
                publish(localApi, data);
            }
        } catch (BlueRiiotException e) {
            if (isCurrent(localApi)) {
                handleError(localApi, e);
            } else {
                logger.debug("Poll result ignored, the bridge was disposed meanwhile");
            }
        } catch (RuntimeException e) {
            // must not reach the scheduler, which would silently stop the polling
            if (isCurrent(localApi)) {
                logger.warn("Unexpected error while polling Blue Riiot, please report it", e);
                updateStatus(ThingStatusDetail.OFFLINE.COMMUNICATION_ERROR, "@text/offline.comm-error.unexpected");
            }
        }
    }

    private void publish(BlueRiiotApi localApi, AccountData data) {
        lastData = data;
        updateStatus(ThingStatus.ONLINE);
        updateBridgeProperties(data);
        for (Thing thing : getThing().getThings()) {
            if (thing.getHandler() instanceof BlueConnectHandler handler) {
                handler.updateFromAccount(data);
            }
        }
        BlueRiiotDiscoveryService discovery = discoveryService;
        if (discovery != null) {
            discovery.publish(data);
        }
        synchronized (jobLock) {
            ScheduledFuture<?> job = pollJob;
            if (isCurrent(localApi) && (job == null || job.isCancelled())) {
                // polling was stopped by a rejected login, but a manual refresh succeeded
                startPolling(localApi, pollInterval);
            }
        }
    }

    private void handleError(BlueRiiotApi localApi, BlueRiiotException e) {
        logger.debug("Blue Riiot poll failed: {}", e.getMessage());
        if (!e.isAuthError()) {
            updateStatus(ThingStatusDetail.OFFLINE.COMMUNICATION_ERROR, e.getMessage());
            return;
        }
        updateStatus(ThingStatusDetail.OFFLINE.CONFIGURATION_ERROR, "@text/offline.conf-error.login-failed");
        synchronized (jobLock) {
            ScheduledFuture<?> job = pollJob;
            if (isCurrent(localApi) && job != null) {
                // repeated failed logins could lock the account
                job.cancel(false);
            }
        }
    }

    private void updateBridgeProperties(AccountData data) {
        StringJoiner devices = new StringJoiner(", ");
        for (DeviceData device : data.allDevices()) {
            devices.add(device.serial + " (" + device.poolName + ")");
        }
        StringJoiner pools = new StringJoiner(", ");
        data.pools().forEach(p -> pools.add(p.name() + " [" + p.id() + "]"));
        Map<String, String> properties = editProperties();
        properties.put(PROPERTY_POOLS, pools.toString());
        properties.put(PROPERTY_DEVICES, devices.toString());
        updateProperties(properties);
    }
}
