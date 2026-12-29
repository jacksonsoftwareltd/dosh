package uk.co.jacksonsoftware.dosh.config

import uk.co.jacksonsoftware.dosh.BuildConfig
import uniffi.bark.Network

/** Endpoints and Bark parameters for the network this build flavor targets. */
data class NetworkConfig(
    val name: String,
    val barkNetwork: Network,
    val arkServer: String,
    val esplora: String,
    val defaultMints: List<String>,
) {
    val isTestnet: Boolean get() = barkNetwork != Network.BITCOIN

    companion object {
        val current: NetworkConfig by lazy {
            NetworkConfig(
                name = BuildConfig.NETWORK,
                barkNetwork = when (BuildConfig.NETWORK) {
                    "mainnet" -> Network.BITCOIN
                    "regtest" -> Network.REGTEST
                    else -> Network.SIGNET
                },
                arkServer = BuildConfig.ARK_SERVER,
                esplora = BuildConfig.ESPLORA.trimEnd('/'),
                defaultMints = BuildConfig.DEFAULT_MINTS.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            )
        }
    }
}
