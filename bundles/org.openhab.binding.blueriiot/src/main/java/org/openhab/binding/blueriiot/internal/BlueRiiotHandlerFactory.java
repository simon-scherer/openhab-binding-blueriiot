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
package org.openhab.binding.blueriiot.internal;

import static org.openhab.binding.blueriiot.internal.BlueRiiotBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.blueriiot.internal.handler.BlueConnectHandler;
import org.openhab.binding.blueriiot.internal.handler.BlueRiiotAccountHandler;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * Creates the handlers of the Blue Riiot binding.
 *
 * @author Simon Scherer - Initial contribution
 */
@NonNullByDefault
@Component(configurationPid = "binding.blueriiot", service = ThingHandlerFactory.class)
public class BlueRiiotHandlerFactory extends BaseThingHandlerFactory {

    private final HttpClient httpClient;

    /**
     * Creates the factory.
     *
     * @param httpClientFactory provides the shared HTTP client of openHAB
     */
    @Activate
    public BlueRiiotHandlerFactory(@Reference HttpClientFactory httpClientFactory) {
        this.httpClient = httpClientFactory.getCommonHttpClient();
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return SUPPORTED_THING_TYPES.contains(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        ThingTypeUID type = thing.getThingTypeUID();
        if (THING_TYPE_ACCOUNT.equals(type)) {
            return new BlueRiiotAccountHandler((Bridge) thing, httpClient);
        }
        if (THING_TYPE_BLUECONNECT.equals(type)) {
            return new BlueConnectHandler(thing);
        }
        return null;
    }
}
