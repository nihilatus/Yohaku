package com.example.ble

import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BleSecurityAndProtocolTest {

    @Test
    fun unauthorizedClientsNeverReceiveOutputAndMultiClientRoutesOnlyToSelectedTarget() {
        val koboA = ConnectedBleClient(address = "AA:BB:CC:DD:EE:01", name = "Kobo-A", utf8Subscribed = true)
        val koboB = ConnectedBleClient(address = "AA:BB:CC:DD:EE:02", name = "Kobo-B", utf8Subscribed = true)
        val rogue = ConnectedBleClient(address = "11:22:33:44:55:66", name = "Unknown", utf8Subscribed = true)

        // None trusted -> refused
        val resNone = BleClientAuthorizationPolicy.resolveTarget(
            clients = listOf(koboA, rogue),
            trustedAddresses = emptySet(),
            selectedTargetAddress = null
        )
        assertTrue(resNone is TargetResolution.UnauthorizedClientsOnly)

        // Two trusted + one rogue, target explicitly set to Kobo-B -> ONLY Kobo-B selected
        val resTargeted = BleClientAuthorizationPolicy.resolveTarget(
            clients = listOf(koboA, koboB, rogue),
            trustedAddresses = setOf(koboA.address, koboB.address),
            selectedTargetAddress = koboB.address
        )
        assertTrue(resTargeted is TargetResolution.AuthorizedTarget)
        assertEquals(koboB.address, (resTargeted as TargetResolution.AuthorizedTarget).client.address)

        // Flags mark only Kobo-B as selected target and rogue as untrusted
        val flagged = BleClientAuthorizationPolicy.applyFlags(
            clients = listOf(koboA, koboB, rogue),
            trustedAddresses = setOf(koboA.address, koboB.address),
            selectedTargetAddress = koboB.address
        )
        assertTrue(flagged[0].isTrusted && !flagged[0].isSelectedTarget)
        assertTrue(flagged[1].isTrusted && flagged[1].isSelectedTarget)
        assertFalse(flagged[2].isTrusted)
        assertFalse(flagged[2].isSelectedTarget)
    }

    @Test
    fun privacyUtilsMasksMacAddressAndRedactsPayloadByDefault() {
        assertEquals("AA:BB:••:••:EE:FF", BlePrivacyUtils.maskMacAddress("AA:BB:CC:DD:EE:FF"))

        val secret = "私人手寫筆記".toByteArray(Charsets.UTF_8)
        val (redactedSummary, redactedHex) = BlePrivacyUtils.formatPayloadLog(
            metadataSummary = "UTF-8 傳送 (18B)",
            verboseSummary = "傳送「私人手寫筆記」(18B)",
            rawBytes = secret,
            verbosePayloadLogging = false
        )
        assertFalse(redactedSummary.contains("私人手寫筆記"))
        assertEquals("", redactedHex)

        val (verboseSummary, verboseHex) = BlePrivacyUtils.formatPayloadLog(
            metadataSummary = "UTF-8 傳送 (18B)",
            verboseSummary = "傳送「私人手寫筆記」(18B)",
            rawBytes = secret,
            verbosePayloadLogging = true
        )
        assertTrue(verboseSummary.contains("私人手寫筆記"))
        assertTrue(verboseHex.isNotEmpty())
    }

    @Test
    fun momojiTxCharacteristicIsNotifyOnlyWithoutReadPermission() {
        val built = BleGattServiceFactory.buildAll(
            customServiceUuid = UUID.fromString(BleConstants.DEFAULT_KOBO_SERVICE_UUID),
            customTxUuid = UUID.fromString(BleConstants.DEFAULT_KOBO_TX_UUID),
            customRxUuid = UUID.fromString(BleConstants.DEFAULT_KOBO_RX_UUID),
            requireEncryptedUtf8Link = false
        )
        val tx = built.customTxChar
        assertEquals(BluetoothGattCharacteristic.PROPERTY_NOTIFY, tx.properties)
        assertEquals(0, tx.permissions and BluetoothGattCharacteristic.PERMISSION_READ)

        // Encrypted option sets encrypted permissions on RX and TX CCCD
        val encryptedBuilt = BleGattServiceFactory.buildAll(
            customServiceUuid = UUID.fromString(BleConstants.DEFAULT_KOBO_SERVICE_UUID),
            customTxUuid = UUID.fromString(BleConstants.DEFAULT_KOBO_TX_UUID),
            customRxUuid = UUID.fromString(BleConstants.DEFAULT_KOBO_RX_UUID),
            requireEncryptedUtf8Link = true
        )
        val customService = encryptedBuilt.orderedServices.last().second
        val rx = customService.getCharacteristic(UUID.fromString(BleConstants.DEFAULT_KOBO_RX_UUID))
        val cccd = encryptedBuilt.customTxChar.getDescriptor(BleConstants.DESC_CCCD)
        assertEquals(BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED, rx.permissions)
        assertTrue((cccd.permissions and BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED) != 0)
    }

    @Test
    fun reassemblerHandlesOutOfOrderChunksAndDeduplicatesRetries() {
        val text = "余白手寫輸入板測試：日本語とEnglish混在！"
        val encoded = BleFramedProtocolCodec.encodeDataChunks(
            messageId = 42,
            text = text,
            maxPacketBytes = 20
        )
        assertTrue(encoded.size >= 3)

        val decodedChunks = encoded.map { BleFramedProtocolCodec.decode(it) as BleFramedPacket.DataChunk }
        val reassembler = BleMessageReceiverReassembler()

        // Deliver chunks in reverse order!
        val results = decodedChunks.reversed().map { reassembler.onDataChunk(it) }
        val delivered = results.filterIsInstance<ReceiverProcessResult.Delivered>()
        assertEquals(1, delivered.size)
        assertEquals(text, delivered.first().text)

        // Replaying chunk 0 again MUST be suppressed as duplicate
        val replay = reassembler.onDataChunk(decodedChunks.first())
        assertTrue(replay is ReceiverProcessResult.DuplicateSuppressed)
    }
}
