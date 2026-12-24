package org.openhab.core.thing;
import org.openhab.core.thing.binding.ThingHandler;
public interface Thing {
 String PROPERTY_VENDOR = "vendor"; String PROPERTY_MODEL_ID = "modelId"; String PROPERTY_SERIAL_NUMBER = "serialNumber";
 String PROPERTY_HARDWARE_VERSION = "hardwareVersion"; String PROPERTY_FIRMWARE_VERSION = "firmwareVersion";
 ThingUID getUID(); ThingTypeUID getThingTypeUID(); ThingUID getBridgeUID(); String getLabel(); ThingHandler getHandler(); ThingStatus getStatus(); org.openhab.core.config.core.Configuration getConfiguration();
 java.util.Map<String, String> getProperties(); }
