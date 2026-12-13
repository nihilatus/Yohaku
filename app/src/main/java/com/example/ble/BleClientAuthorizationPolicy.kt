package com.example.ble

internal sealed interface TargetResolution {
    data class AuthorizedTarget(val client: ConnectedBleClient) : TargetResolution
    data object NoConnectedClient : TargetResolution
    data class UnauthorizedClientsOnly(val connectedCount: Int) : TargetResolution
}

/**
 * Pure authorization and output-target routing policy for connected BLE clients.
 *
 * Guarantees:
 * - Unauthorized (untrusted) clients NEVER receive handwriting text or control keys.
 * - Text is routed to a single active authorized target device instead of broadcast to all clients.
 */
internal object BleClientAuthorizationPolicy {

    fun resolveEffectiveTargetAddress(
        clients: List<ConnectedBleClient>,
        trustedAddresses: Set<String>,
        selectedTargetAddress: String?
    ): String? {
        val trustedConnected = clients.filter { it.address in trustedAddresses }
        if (trustedConnected.isEmpty()) return null
        if (selectedTargetAddress != null && trustedConnected.any { it.address == selectedTargetAddress }) {
            return selectedTargetAddress
        }
        return trustedConnected.first().address
    }

    fun applyFlags(
        clients: List<ConnectedBleClient>,
        trustedAddresses: Set<String>,
        selectedTargetAddress: String?
    ): List<ConnectedBleClient> {
        val effectiveTarget = resolveEffectiveTargetAddress(clients, trustedAddresses, selectedTargetAddress)
        return clients.map { client ->
            val trusted = client.address in trustedAddresses
            client.copy(
                isTrusted = trusted,
                isSelectedTarget = trusted && client.address == effectiveTarget
            )
        }
    }

    fun resolveTarget(
        clients: List<ConnectedBleClient>,
        trustedAddresses: Set<String>,
        selectedTargetAddress: String?
    ): TargetResolution {
        if (clients.isEmpty()) return TargetResolution.NoConnectedClient
        val flagged = applyFlags(clients, trustedAddresses, selectedTargetAddress)
        val target = flagged.firstOrNull { it.isSelectedTarget && it.isTrusted }
            ?: return TargetResolution.UnauthorizedClientsOnly(clients.size)
        return TargetResolution.AuthorizedTarget(target)
    }
}
