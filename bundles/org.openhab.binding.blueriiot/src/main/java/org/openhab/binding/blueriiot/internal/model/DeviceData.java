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
package org.openhab.binding.blueriiot.internal.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Everything known about one Blue Connect device after a poll.
 *
 * @author Simon Scherer - Initial contribution
 */
@NonNullByDefault
public class DeviceData {

    /** Serial number (key) as used by the cloud. */
    public final String serial;
    /** ID of the pool. */
    public final String poolId;
    /** Name of the pool. */
    public final String poolName;
    /** Product name, e.g. Blue Connect Go. */
    public @Nullable String productName;
    /** Product type as reported by the cloud. */
    public @Nullable String productType;
    /** Hardware generation. */
    public @Nullable Integer hwGeneration;
    /** Firmware version. */
    public @Nullable String firmware;
    /** True if the battery is low. */
    public @Nullable Boolean batteryLow;
    /** Last measurement received via Bluetooth. */
    public @Nullable Instant lastMeasureBle;
    /** Last measurement received via Sigfox. */
    public @Nullable Instant lastMeasureSigfox;
    /** Last measurement received via the Blue Extender. */
    public @Nullable Instant lastMeasureWifi;
    /** Time of the last device measurement in the measurement list. */
    public @Nullable Instant lastBlueMeasurement;
    /** Newest values, a name may occur twice (device and test strip). */
    public final List<MeasurementValue> measurements = new ArrayList<>();

    /**
     * Creates the data of one device.
     *
     * @param serial serial number (key) of the device as used by the cloud
     * @param poolId id of the pool the device belongs to
     * @param poolName name of that pool
     */
    public DeviceData(String serial, String poolId, String poolName) {
        this.serial = serial;
        this.poolId = poolId;
        this.poolName = poolName;
    }

    /**
     * The most relevant value for a measurement name. The cloud may return a name twice (device and test strip):
     * not expired wins, then device over strip, then the newest.
     */
    public Optional<MeasurementValue> best(String name) {
        return measurements.stream().filter(m -> name.equals(m.name()))
                .max(Comparator.comparing((MeasurementValue m) -> !m.expired())
                        .thenComparing((MeasurementValue m) -> !m.isStrip())
                        .thenComparing((MeasurementValue m) -> timestampOrEpoch(m.timestamp())));
    }

    /** Newest of all known "last measurement" timestamps. */
    public @Nullable Instant lastMeasurement() {
        Instant result = lastBlueMeasurement;
        for (Instant candidate : new @Nullable Instant[] { lastMeasureBle, lastMeasureSigfox, lastMeasureWifi }) {
            if (candidate != null && (result == null || candidate.isAfter(result))) {
                result = candidate;
            }
        }
        return result;
    }

    private static Instant timestampOrEpoch(@Nullable Instant instant) {
        return instant == null ? Instant.EPOCH : instant;
    }
}
