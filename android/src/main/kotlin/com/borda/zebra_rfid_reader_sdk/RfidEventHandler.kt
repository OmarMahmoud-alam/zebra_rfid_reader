package com.borda.zebra_rfid_reader_sdk

import android.util.Log
import com.borda.zebra_rfid_reader_sdk.utils.*
import com.zebra.rfid.api3.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Most tags the SDK hands back per getReadTags call. */
private const val READ_BATCH = 100

/**
 * Handles RFID events such as tag reads, status changes, and disconnections.
 *
 * @property reader The RFID reader instance.
 * @property tagHandlerEvent The event handler for tag data events.
 * @property tagFindHandler The event handler for tag find events.
 */
class RfidEventHandler(
    private var reader: RFIDReader,
    private var tagHandlerEvent: TagDataEventHandler,
    private var tagFindHandler: TagDataEventHandler,
    private var readTagEvent: TagDataEventHandler,
) :
    RfidEventsListener {

    /**
     * Handles RFID read events.
     *
     * @param e The RFID read event.
     */
    override fun eventReadNotify(e: RfidReadEvents) {
        drainReadTags()
    }

    /**
     * Sends every tag waiting in the SDK buffer to Flutter.
     *
     * getReadTags returns at most [READ_BATCH] tags per call and null when the buffer is
     * empty, so keep reading until a short batch comes back. Reading only one batch per
     * event left tags behind in large counts, and tags still buffered when the trigger
     * was released were never delivered.
     */
    @Synchronized
    private fun drainReadTags() {
        while (true) {
            val myTags: Array<TagData?>? = try {
                reader.Actions.getReadTags(READ_BATCH)
            } catch (e: Exception) {
                Log.d(LOG_TAG, "getReadTags failed: ${e.message}")
                null
            }
            if (myTags.isNullOrEmpty()) return

            for (tag in myTags) {
                if (tag == null) continue
                if (tag.isContainsLocationInfo) {
                    TagLocationingResponse.setDistancePercent(tag.LocationInfo.relativeDistance.toInt())
                    tagFindHandler.sendEvent(TagLocationingResponse.toJson())
                } else {
                    val tagData = TagDataResponse(
                        tag.tagID,
                        Date(System.currentTimeMillis()).toString()
                    )
                    readTagEvent.sendEvent(tagData.toJson())
                }
            }
            if (myTags.size < READ_BATCH) return
        }
    }

    /**
     * Handles RFID status events.
     *
     * @param rfidStatusEvents The RFID status event.
     */
    override fun eventStatusNotify(rfidStatusEvents: RfidStatusEvents) {

        /// Battery Event
        if (rfidStatusEvents.StatusEventData.statusEventType === STATUS_EVENT_TYPE.BATTERY_EVENT) {
//            val batteryData: Events.BatteryData = rfidStatusEvents.StatusEventData.BatteryData
//            Log.d(LOG_TAG, "Battery Event: $batteryData")
//            Log.d(LOG_TAG, "IS CHARGING -> ${batteryData.charging}")

            ReaderResponse.setConnectionStatus(ConnectionStatus.connected)
//            ReaderResponse.setBatteryLevel(batteryData.level.toString())
            tagHandlerEvent.sendEvent(ReaderResponse.toJson())

        }

        /// Disconnection Event
        if (rfidStatusEvents.StatusEventData.statusEventType === STATUS_EVENT_TYPE.DISCONNECTION_EVENT) {
            Log.d(LOG_TAG, "DISCONNECTION_EVENT")
            reader.disconnect()

            ReaderResponse.disconnected()
            TagLocationingResponse.reset()
            tagHandlerEvent.sendEvent(ReaderResponse.toJson())
            tagFindHandler.sendEvent(TagLocationingResponse.toJson())

        }

        /// Inventory Stop Event: deliver the tags still in the buffer when reading stopped.
        if (rfidStatusEvents.StatusEventData.statusEventType === STATUS_EVENT_TYPE.INVENTORY_STOP_EVENT) {
            drainReadTags()
        }

        /// Handheld Trigger Event
        if (rfidStatusEvents.StatusEventData.statusEventType === STATUS_EVENT_TYPE.HANDHELD_TRIGGER_EVENT) {

            if (rfidStatusEvents.StatusEventData.HandheldTriggerEventData.handheldEvent === HANDHELD_TRIGGER_EVENT_TYPE.HANDHELD_TRIGGER_PRESSED) {
                Log.d(LOG_TAG, "HANDHELD_TRIGGER_PRESSED")
                onTriggerPressed()
            }
            if (rfidStatusEvents.StatusEventData.HandheldTriggerEventData.handheldEvent === HANDHELD_TRIGGER_EVENT_TYPE.HANDHELD_TRIGGER_RELEASED) {
                Log.d(LOG_TAG, "HANDHELD_TRIGGER_RELEASED")
                onTriggerReleased()
            }
        }
    }

    /**
     * Performs an RFID inventory operation.
     */
    @Synchronized
    fun onTriggerPressed() {
        // check reader connection
        if (!isReaderConnected()) return
        try {
            var triggerMode: TriggerMode = BordaHandheldTrigger.getMode()

            if (triggerMode == TriggerMode.INVENTORY_PERFORM) {
                reader.Actions.Inventory.perform()

            } else if (triggerMode == TriggerMode.TAG_LOCATIONING_PERFORM) {
                val tagLocationing = TagLocationingResponse.getTag()
                reader.Actions.TagLocationing.Perform(tagLocationing, null, null);
            }
        } catch (e: InvalidUsageException) {
            e.printStackTrace()
        } catch (e: OperationFailureException) {
            e.printStackTrace()
        }
    }

    /**
     * Stops the RFID inventory operation.
     */
    @Synchronized
    fun onTriggerReleased() {
        // check reader connection
        if (!isReaderConnected()) return
        try {
            var triggerMode: TriggerMode = BordaHandheldTrigger.getMode()

            if (triggerMode == TriggerMode.INVENTORY_PERFORM) {
                reader.Actions.Inventory.stop()
                drainReadTags()

            } else if (triggerMode == TriggerMode.TAG_LOCATIONING_PERFORM) {
                reader.Actions.TagLocationing.Stop()
            }
        } catch (e: InvalidUsageException) {
            e.printStackTrace()
        } catch (e: OperationFailureException) {
            e.printStackTrace()
        }
    }

    /**
     * Checks if the RFID reader is connected.
     *
     * @return True if the RFID reader is connected, false otherwise.
     */
    private fun isReaderConnected(): Boolean {
        return if (reader.isConnected) true else {
            Log.d(LOG_TAG, "READER NOT CONNECTED")
            false
        }
    }
}