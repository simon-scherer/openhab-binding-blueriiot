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

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.blueriiot.internal.BlueRiiotBindingConstants;
import org.openhab.binding.blueriiot.internal.model.AccountData;
import org.openhab.binding.blueriiot.internal.model.DeviceData;
import org.openhab.binding.blueriiot.internal.model.MeasurementValue;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests {@link BlueConnectHandler}. Mockito has no null annotations, hence the suppression.
 *
 * @author Simon Scherer - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public class BlueConnectHandlerTest {

    private static final String SERIAL = "0A1B2C3D";
    private static final int WAIT_MS = 20_000;
    private static final ThingUID BRIDGE_UID = new ThingUID(BlueRiiotBindingConstants.THING_TYPE_ACCOUNT, "test");
    private static final ThingUID THING_UID = new ThingUID(BlueRiiotBindingConstants.THING_TYPE_BLUECONNECT, BRIDGE_UID,
            "pool");
    private static final ThingStatusInfo ONLINE = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);

    private final Bridge bridge = mock(Bridge.class);
    private final Thing thing = mock(Thing.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final BlueRiiotAccountHandler account = mock(BlueRiiotAccountHandler.class);
    private final BlueConnectHandler handler = new BlueConnectHandler(thing);

    @BeforeEach
    public void setUp() {
        when(thing.getUID()).thenReturn(THING_UID);
        when(thing.getBridgeUID()).thenReturn(BRIDGE_UID);
        when(thing.getProperties()).thenReturn(Map.of());
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("serial", SERIAL)));
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridge.getHandler()).thenReturn(account);
        handler.setCallback(callback);
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    @Test
    public void whenBridgeHasDataThenValuesArePublished() {
        when(account.getLastData()).thenReturn(data(SERIAL));

        handler.initialize();

        verify(callback).statusUpdated(eq(thing), argThat(s -> s.getStatus() == ThingStatus.ONLINE));
        verify(callback).stateUpdated(channel("ph"), new DecimalType(7.4));
        verify(callback).stateUpdated(channel("ph-status"), new StringType("OK"));
    }

    @Test
    public void whenDeviceIsNotInAccountThenStatusIsConfigurationError() {
        when(account.getLastData()).thenReturn(data("FFFFFFFF"));

        handler.initialize();

        verify(callback).statusUpdated(eq(thing),
                argThat(s -> s.getStatusDetail() == ThingStatusDetail.CONFIGURATION_ERROR));
    }

    @Test
    public void whenBridgeComesOnlineThenDataIsTakenOver() {
        when(bridge.getStatus()).thenReturn(ThingStatus.OFFLINE);
        handler.initialize();
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(account.getLastData()).thenReturn(data(SERIAL));

        handler.bridgeStatusChanged(ONLINE);

        verify(callback).statusUpdated(eq(thing), argThat(s -> s.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    public void whenFetchIsCommandedThenSwitchIsReset() throws Exception {
        handler.initialize();

        handler.handleCommand(channel("fetch-measurement"), OnOffType.ON);

        verify(account, timeout(WAIT_MS)).fetchMeasurement(SERIAL);
        verify(callback, timeout(WAIT_MS)).stateUpdated(channel("fetch-measurement"), OnOffType.OFF);
    }

    @Test
    public void whenDisposedThenNothingIsPublished() {
        handler.initialize();
        handler.dispose();
        clearInvocations(callback);

        handler.updateFromAccount(data(SERIAL));
        handler.bridgeStatusChanged(ONLINE);

        verify(callback, never()).statusUpdated(any(), any());
        verify(callback, never()).stateUpdated(any(), any());
    }

    @ParameterizedTest
    @CsvSource({ "temperature, temperature, °C", "orp, orp, mV", "conductivity, conductivity, µS/cm",
            "salinity, salinity, g/l", "salt, salt, ppm", "tds, tds, ppm", "fcl, free-chlorine, mg/l",
            "ccl, combined-chlorine, mg/l", "tcl, total-chlorine, mg/l", "ta, alkalinity, mg/l",
            "cya, cyanuric-acid, mg/l", "cal, calcium-hardness, mg/l" })
    public void whenValueHasUnitThenItIsPublishedInThatUnit(String apiName, String channelId, String unit) {
        when(account.getLastData()).thenReturn(data(SERIAL, apiName, 25));

        handler.initialize();

        verify(callback).stateUpdated(eq(channel(channelId)),
                argThat(s -> s instanceof QuantityType<?> quantity
                        && quantity.toUnit(unit) instanceof QuantityType<?> converted
                        && Math.abs(converted.doubleValue() - 25) < 0.0001));
    }

    private static ChannelUID channel(String id) {
        return new ChannelUID(THING_UID, id);
    }

    private static AccountData data(String serial) {
        return data(serial, "ph", 7.4);
    }

    private static AccountData data(String serial, String name, double value) {
        DeviceData device = new DeviceData(serial, "pool-1", "Garden Pool");
        device.measurements.add(new MeasurementValue(name, value, null, false, 7.2, 7.6, 6.6, 8.4, "device"));
        return new AccountData(List.of(), Map.of(serial, device));
    }
}
