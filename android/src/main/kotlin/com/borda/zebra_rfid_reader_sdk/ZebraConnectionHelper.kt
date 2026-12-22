package com.borda.zebra_rfid_reader_sdk

import android.content.ContentValues.TAG
import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.borda.zebra_rfid_reader_sdk.utils.*
import com.zebra.rfid.api3.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Tags expected in front of the reader at one moment, not in the whole count. */
private const val TAG_POPULATION: Short = 200


/**
 * ZebraConnectionHelper is a helper class for connecting to a Zebra RFID reader via Bluetooth
 * and managing the configuration of the device.
 *
 * @property context Application context.
 * @property tagFindHandler A lambda function to handle tag locationing events.
 */
class ZebraConnectionHelper(
    private var context: Context,
    private var tagHandlerEvent: TagDataEventHandler,
    private var tagFindHandler: TagDataEventHandler,
    private var readTagEvent: TagDataEventHandler,
) :
    ViewModel() {
    private var readers: Readers
    private var availableRFIDReaderList: ArrayList<ReaderDevice>? = null
    private var readerDevice: ReaderDevice? = null
    private var reader: RFIDReader? = null
    private var rfidEventHandler: RfidEventHandler? = null


    init {
        Log.d(LOG_TAG, "Creating reader for bluetooth connection")
        readers = Readers(context, ENUM_TRANSPORT.BLUETOOTH)
    }

    override fun onCleared() {
        dispose()
        super.onCleared()
    }

    /**
     * Connects to the RFID reader with the given user configuration.
     *
     * @param readerConfig User configuration.
     */
    @Synchronized
    fun connect(name: String, readerConfig: HashMap<String, Any>) {
        viewModelScope.launch(Dispatchers.IO) {


            ReaderResponse.setConnectionStatus(ConnectionStatus.connecting)
            ReaderResponse.setName(name)
            tagHandlerEvent.sendEvent(ReaderResponse.toJson())

            Log.d(LOG_TAG, "connect called! ADDRESS -> $name")
            if (reader != null && reader!!.isConnected) {
                Log.d(LOG_TAG, "Reader is not null, disconnecting")
                reader!!.disconnect()
            }
            try {
                clearConfiguration()
                Log.d(LOG_TAG, "Reader is created")
                availableRFIDReaderList = readers.GetAvailableRFIDReaderList()
                if (availableRFIDReaderList != null) {
                    Log.d(LOG_TAG, "Readers found: " + availableRFIDReaderList.toString())

                    if (availableRFIDReaderList!!.size != 0) {
                        /// get first reader from list
                        readerDevice =
                            availableRFIDReaderList!!.first { readerDevice ->
                                readerDevice.name == name
                            }

                        reader = readerDevice?.rfidReader

                        if (reader != null) {
                            Log.d(LOG_TAG, "Connecting to reader")
                            reader!!.connect()
                            Log.d(LOG_TAG, "Connected! : Device -> ${readerDevice!!.name}")

                            /// Configure the reader with the user configuration
                            configureReader(readerConfig)

                            /// Trigger battery status
                            reader!!.Config.getDeviceStatus(true, true, false)

                            ReaderResponse.setConnectionStatus(ConnectionStatus.connected)
                            tagHandlerEvent.sendEvent(ReaderResponse.toJson())

                        }
                    }
                }

            } catch (e: InvalidUsageException) {
                e.printStackTrace()
                Log.d(LOG_TAG, "CONNECTION FAILED 1 -> InvalidUsageException")
                ReaderResponse.setAsConnectionError()
                tagHandlerEvent.sendEvent(ReaderResponse.toJson())

            } catch (e: OperationFailureException) {
                if (e.results == RFIDResults.RFID_READER_REGION_NOT_CONFIGURED) {
                    setDefaultRegion("TUR", name, readerConfig)
                }

                e.printStackTrace()
                Log.d(LOG_TAG, "CONNECTION FAILED 2 ->  ${e.results}")
                ReaderResponse.setAsConnectionError()
                tagHandlerEvent.sendEvent(ReaderResponse.toJson())

            }
        }
    }


    /**
     * Finds the tag with the given tag ID.
     *
     * @param tag The tag ID to find.
     */
    @Synchronized
    fun findTheTag(tag: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (reader != null && reader!!.isConnected) {
                    Log.d(LOG_TAG, "findTheTag called!")
                    BordaHandheldTrigger.setMode(TriggerMode.TAG_LOCATIONING_PERFORM)
                    TagLocationingResponse.setTag(tag)
                    TagLocationingResponse.setAnyReaderConnected(true)
                    tagFindHandler.sendEvent(TagLocationingResponse.toJson())
                }
            } catch (e: InvalidUsageException) {
                e.printStackTrace()
                Log.d(LOG_TAG, "InvalidUsageException " + e.vendorMessage)
            } catch (e: OperationFailureException) {
                e.printStackTrace()
                Log.d(
                    LOG_TAG, "OperationFailureException " + e.vendorMessage
                )
            }
        }
    }

    /**
     * Stops finding the tag.
     */
    @Synchronized
    fun stopFindingTheTag() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (reader != null && reader!!.isConnected) {
                    Log.d(LOG_TAG, "stopFindingTag called!")
                    BordaHandheldTrigger.setMode(TriggerMode.INVENTORY_PERFORM)
                    TagLocationingResponse.reset()
                    tagFindHandler.sendEvent(TagLocationingResponse.toJson())
                }
            } catch (e: InvalidUsageException) {
                e.printStackTrace()
                Log.d(LOG_TAG, "InvalidUsageException " + e.vendorMessage)
            } catch (e: OperationFailureException) {
                e.printStackTrace()
                Log.d(
                    LOG_TAG, "OperationFailureException " + e.vendorMessage
                )
            }
        }
    }

    /**
     * Resets the RFID reader configuration and clears associated resources.
     */
    private fun clearConfiguration() {
        readers = Readers(context, ENUM_TRANSPORT.BLUETOOTH)
        availableRFIDReaderList = null
        readerDevice = null
        reader = null
        rfidEventHandler = null
    }

    /**
     * Disconnects the RFID reader and cleans up all resources.
     */
    @Synchronized
    fun disconnect() {
        try {
            reader!!.disconnect()

            ReaderResponse.reset()
            tagHandlerEvent.sendEvent(ReaderResponse.toJson())

        } catch (e: InvalidUsageException) {
            e.printStackTrace()
            Log.d(LOG_TAG, "InvalidUsageException " + e.vendorMessage)
        } catch (e: OperationFailureException) {
            e.printStackTrace()
            Log.d(
                LOG_TAG, "OperationFailureException " + e.vendorMessage
            )
        }
    }

    /**
     * Configures the reader.
     *
     * @param readerConfig User configuration.
     */
    @Synchronized
    private fun configureReader(readerConfig: HashMap<String, Any>) {
        if (reader!!.isConnected) {
            Log.d(TAG, "ConfigureReader " + reader!!.hostName)

            val antennaPower = readerConfig["antennaPower"] as Int? ?: getMaxAntennaPower()
            val beeperVolume = readerConfig["beeperVolume"] as Int
            val isDynamicPowerEnable = readerConfig["isDynamicPowerEnable"] as Boolean

            val triggerInfo = TriggerInfo()
            triggerInfo.StartTrigger.triggerType = START_TRIGGER_TYPE.START_TRIGGER_TYPE_IMMEDIATE
            triggerInfo.StopTrigger.triggerType = STOP_TRIGGER_TYPE.STOP_TRIGGER_TYPE_IMMEDIATE

            // Each setting is applied on its own, so one the reader rejects doesn't
            // skip the ones after it. The rejected ones are reported to Flutter.
            val errors = mutableListOf<String>()
            fun step(name: String, apply: () -> Unit) {
                try {
                    apply()
                } catch (e: Exception) {
                    val reason = when (e) {
                        is OperationFailureException -> "${e.results} ${e.vendorMessage}"
                        is InvalidUsageException -> "${e.info} ${e.vendorMessage}"
                        else -> e.toString()
                    }
                    Log.e(LOG_TAG, "configureReader: $name failed -> $reason")
                    errors.add(name)
                }
            }

            step("events") {
                rfidEventHandler = RfidEventHandler(reader!!, tagHandlerEvent, tagFindHandler, readTagEvent)
                reader!!.Events.addEventsListener(rfidEventHandler)
                reader!!.Events.setHandheldEvent(true)
                reader!!.Events.setTagReadEvent(true)
                reader!!.Events.setBatteryEvent(true)
                reader!!.Events.setReaderDisconnectEvent(true)
                reader!!.Events.setOperationEndSummaryEvent(true)
                reader!!.Events.setInventoryStartEvent(true)
                reader!!.Events.setInventoryStopEvent(true)
                reader!!.Events.setAttachTagDataWithReadEvent(false)
                reader!!.Events.setInfoEvent(true)
            }
            step("trigger") {
                reader!!.Config.setTriggerMode(ENUM_TRIGGER_MODE.RFID_MODE, true)
                reader!!.Config.startTrigger = triggerInfo.StartTrigger
                reader!!.Config.stopTrigger = triggerInfo.StopTrigger
            }
            step("session") { if (!setSession()) errors.add("tagPopulation") }
            step("filters") { reader!!.Actions.PreFilters.deleteAll() }
            step("dynamicPower") { setDynamicPower(isDynamicPowerEnable) }
            step("beeper") { setBeeperVolumeConfig(beeperVolume) }
            step("antennaPower") { if (!setAntennaConfig(antennaPower)) errors.add("rfProfile") }
            ReaderResponse.setConfigErrors(errors)
        }
    }

    /**
     * Session S2: a tag that has been read stays quiet while the reader powers it, which
     * leaves the air free for weak tags. S1 wakes it again after 0.5-5 s.
     *
     * AB_FLIP reads both groups in turn. With state A only, tags still quiet from a
     * previous count (or from another reader) would be missing from a new one.
     *
     * The tag population goes to the reader in the same command, so when the reader
     * rejects it, the session is applied again with the reader's own value.
     *
     * @return false when [TAG_POPULATION] was rejected.
     */
    private fun setSession(): Boolean {
        val control = reader!!.Config.Antennas.getSingulationControl(1)
        val readerPopulation = control.tagPopulation
        control.session = SESSION.SESSION_S2
        control.Action.inventoryState = INVENTORY_STATE.INVENTORY_STATE_AB_FLIP
        control.Action.slFlag = SL_FLAG.SL_ALL
        control.tagPopulation = TAG_POPULATION
        val accepted = try {
            reader!!.Config.Antennas.setSingulationControl(1, control)
            true
        } catch (e: OperationFailureException) {
            Log.e(LOG_TAG, "Tag population $TAG_POPULATION rejected: ${e.results} ${e.vendorMessage}")
            control.tagPopulation = readerPopulation
            reader!!.Config.Antennas.setSingulationControl(1, control)
            false
        }
        Log.d(LOG_TAG, "Session S2 AB_FLIP set, tag population ${control.tagPopulation} (was $readerPopulation)")
        return accepted
    }

    /**
     * Sets the default region.
     *
     * @param region The region code.
     * @param name The reader name.
     * @param readerConfig User configuration.
     */
    private fun setDefaultRegion(
        region: String,
        name: String,
        readerConfig: HashMap<String, Any>
    ) {
        try {
            if (reader != null) {
                val regulatoryConfig = reader!!.Config.regulatoryConfig
                val regions = reader!!.ReaderCapabilities.SupportedRegions
                val len = regions.length()
                for (i in 0 until len) {
                    val regionInfo = regions.getRegionInfo(i)

                    if (region == regionInfo.regionCode) {
                        val channels = arrayOf("865700", "866300", "866900", "867500")
                        regulatoryConfig.region = regionInfo.regionCode
                        regulatoryConfig.setEnabledChannels(channels)
                        regulatoryConfig.setIsHoppingOn(true)
                        reader!!.Config.regulatoryConfig = regulatoryConfig
                    }
                }
                connect(name, readerConfig)
            }
        } catch (e: InvalidUsageException) {
            e.printStackTrace()
            Log.d(LOG_TAG, "setDefaultRegion2 -> InvalidUsageException " + e.vendorMessage)
        } catch (e: OperationFailureException) {
            e.printStackTrace()
            Log.d(
                LOG_TAG, "setDefaultRegion2 -> OperationFailureException " + e.vendorMessage
            )
        }
    }

    /**
     * Retrieves the list of paired RFID readers.
     *
     * @return The list of paired RFID readers.
     */
    fun getAvailableReaderList(): java.util.ArrayList<ReaderDevice> {
        return readers.GetAvailableRFIDReaderList()
    }

    /**
     * Sets the transmit power and the RF profile.
     *
     * Both go to the reader in one command, so a rejected profile would lose the power
     * too: the next profile is tried, and profile 0 last.
     *
     * @param transmitPowerIndex Transmit power index.
     * @return false when the reader has Miller profiles but rejected all of them.
     */
    fun setAntennaConfig(transmitPowerIndex: Int): Boolean {
        val config = reader!!.Config.Antennas.getAntennaRfConfig(1)
        // The SDK rejects the whole command when the index is above the reader's maximum.
        config.transmitPowerIndex = transmitPowerIndex.coerceIn(0, getMaxAntennaPower())

        val profiles = millerProfiles()
        val applied = profiles.firstOrNull { profile ->
            config.setrfModeTableIndex(profile.modeIdentifer.toLong())
            config.tari = profile.minTariValue.toLong()
            try {
                reader!!.Config.Antennas.setAntennaRfConfig(1, config)
                true
            } catch (e: OperationFailureException) {
                Log.e(LOG_TAG, "RF profile ${profile.modeIdentifer} rejected: ${e.results} ${e.vendorMessage}")
                false
            }
        }
        if (applied == null) {
            config.setrfModeTableIndex(0)
            config.tari = 0
            reader!!.Config.Antennas.setAntennaRfConfig(1, config)
        }
        Log.d(
            LOG_TAG,
            "RF profile ${applied?.modeIdentifer ?: 0} (${applied?.let { millerName(it) } ?: "default"}), " +
                "power index ${config.transmitPowerIndex} of ${getMaxAntennaPower()}"
        )
        setAntennaRange()
        return applied != null || profiles.isEmpty()
    }

    /**
     * The reader's Miller profiles, best first: Miller 4, then 8, then 2, and the slowest
     * data rate first within each. Miller repeats each bit, so the weak answer of a tag
     * lying against gold survives noise that breaks the faster FM0.
     */
    private fun millerProfiles(): List<RFModeTableEntry> {
        // Throws when the reader reported no profiles at all.
        val table = runCatching { reader!!.ReaderCapabilities.RFModes.getRFModeTableInfo(0) }
            .getOrNull() ?: return emptyList()
        val entries = (0 until table.length()).mapNotNull { table.getRFModeTableEntryInfo(it) }
        return listOf(MODULATION.MV_4, MODULATION.MV_8, MODULATION.MV_2).flatMap { modulation ->
            entries.filter { it.modulation == modulation }.sortedBy { it.bdrValue }
        }
    }

    private fun millerName(profile: RFModeTableEntry): String = when (profile.modulation) {
        MODULATION.MV_4 -> "Miller 4"
        MODULATION.MV_8 -> "Miller 8"
        else -> "Miller 2"
    }

    /**
     * Sets the antenna range.
     */

    private fun setAntennaRange() {
        var transmitPowerLevelValues = reader!!.ReaderCapabilities.transmitPowerLevelValues
        var antennaRange: IntArray =
            intArrayOf(transmitPowerLevelValues.first(), transmitPowerLevelValues.last())
        ReaderResponse.setAntennaRange(antennaRange)
        tagHandlerEvent.sendEvent(ReaderResponse.toJson())
    }

    /** Index of the reader's highest supported power. */
    private fun getMaxAntennaPower(): Int =
        reader!!.ReaderCapabilities.transmitPowerLevelValues.lastIndex

    /**
     * Sets the dynamic power optimization.
     *
     * @param setEnable Enable dynamic power optimization.
     */
    fun setDynamicPower(setEnable: Boolean) {
        reader!!.Config.dpoState =
            if (setEnable) DYNAMIC_POWER_OPTIMIZATION.ENABLE else DYNAMIC_POWER_OPTIMIZATION.DISABLE
    }

    /**
     * Sets the beeper volume configuration.
     *
     * @param level Beeper volume level.
     */
    fun setBeeperVolumeConfig(level: Int) {
        val config = when (level) {
            0 -> BEEPER_VOLUME.QUIET_BEEP
            1 -> BEEPER_VOLUME.LOW_BEEP
            2 -> BEEPER_VOLUME.MEDIUM_BEEP
            3 -> BEEPER_VOLUME.HIGH_BEEP
            else -> return
        }
        reader!!.Config.beeperVolume = config
    }

    /**
     * Disposes resources.
     */
    fun dispose() {
        try {
            if (reader != null) {
                reader!!.disconnect()
                reader = null
                readers.Dispose()
            }

        } catch (e: Exception) {
            e.printStackTrace()
        }
    }


}


