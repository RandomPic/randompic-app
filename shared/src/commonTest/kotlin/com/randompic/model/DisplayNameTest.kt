package com.randompic.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DisplayNameTest {

    @Test
    fun anOrdinaryNameIsKept() {
        assertEquals("Alice", sanitizeDisplayName("Alice"))
        assertEquals("Jean-Éric", sanitizeDisplayName("Jean-Éric"))
        assertEquals("Zoé 🎉", sanitizeDisplayName("Zoé 🎉"))
    }

    @Test
    fun spacesAreTrimmedAndCollapsed() {
        assertEquals("Anne Marie", sanitizeDisplayName("  Anne \t\n  Marie  "))
    }

    @Test
    fun controlAndInvisibleCharactersAreRemoved() {
        assertEquals("Bob", sanitizeDisplayName("B\u0000o\u0007b\u001B"))
        assertEquals("Bob", sanitizeDisplayName("​B‎o‮b﻿"))
        assertEquals("Bob", sanitizeDisplayName("Bob"))
    }

    @Test
    fun aLoneSurrogateIsRemoved() {
        assertEquals("Bob", sanitizeDisplayName("Bo\uD83Db"))
        assertEquals("Bob", sanitizeDisplayName("Bob\uDE00"))
    }

    @Test
    fun aLongNameIsCutToTheLimit() {
        assertEquals("x".repeat(MAX_DISPLAY_NAME_LENGTH), sanitizeDisplayName("x".repeat(10_000)))
    }

    @Test
    fun theCutNeverSplitsAnEmojiNorEndsOnASpace() {
        val prefix = "x".repeat(MAX_DISPLAY_NAME_LENGTH - 1)

        assertEquals(prefix, sanitizeDisplayName(prefix + "🎉🎉"))
        assertEquals(prefix, sanitizeDisplayName(prefix + " yy"))
    }

    @Test
    fun aNameWithNothingToShowIsRefused() {
        assertNull(sanitizeDisplayName(""))
        assertNull(sanitizeDisplayName(" \n\t "))
        assertNull(sanitizeDisplayName("\u0000​‮"))
    }
}
