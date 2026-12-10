package com.randompic.session

import com.randompic.model.FALLBACK_DISPLAY_NAME
import com.randompic.model.sanitizeDisplayName
import com.randompic.transport.DiscoveredEndpoint
import com.randompic.transport.PendingConnection

/** A name heard over the radio, cleaned before any screen shows it (audit S9). */
internal fun displayableName(raw: String): String = sanitizeDisplayName(raw) ?: FALLBACK_DISPLAY_NAME

internal fun DiscoveredEndpoint.withDisplayableName() = copy(endpointName = displayableName(endpointName))

internal fun PendingConnection.withDisplayableName() = copy(endpointName = displayableName(endpointName))
