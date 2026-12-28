package com.nuvio.tv.data.repository

enum class DiscoveryFailure { NETWORK, RATE_LIMIT, CONFIGURATION }

class DiscoveryException(val failure: DiscoveryFailure) : Exception(failure.name)