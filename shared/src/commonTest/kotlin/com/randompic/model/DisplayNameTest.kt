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

    // --- One name per player (issue #239) ----------------------------------------------------

    @Test
    fun aNameNobodyHasIsKept() {
        assertEquals("Léa", distinctDisplayName("Léa", emptyList()))
        assertEquals("Léa", distinctDisplayName("Léa", listOf("Léo", "Lea")))
    }

    @Test
    fun aNameAlreadyTakenGetsTheFirstFreeNumber() {
        assertEquals("Léa 2", distinctDisplayName("Léa", listOf("Léa")))
        assertEquals("Léa 3", distinctDisplayName("Léa", listOf("Léa", "Léa 2")))
        assertEquals("Léa 2", distinctDisplayName("Léa", listOf("Léa", "Léa 3")))
    }

    @Test
    fun caseAndSpacesDoNotTellTwoNamesApart() {
        assertEquals("LÉA 2", distinctDisplayName("LÉA", listOf("Léa")))
        assertEquals("Anne Marie 2", distinctDisplayName("Anne Marie", listOf("annemarie")))
        assertEquals("Léa 3", distinctDisplayName("Léa", listOf("léa", "LÉA2")))
    }

    @Test
    fun aNumberedNameStaysWithinTheLimit() {
        val long = "x".repeat(MAX_DISPLAY_NAME_LENGTH)
        val second = distinctDisplayName(long, listOf(long))
        assertEquals("x".repeat(MAX_DISPLAY_NAME_LENGTH - 2) + " 2", second)

        val taken = listOf(long) + (2..9).map { "x".repeat(MAX_DISPLAY_NAME_LENGTH - 2) + " $it" }
        assertEquals("x".repeat(MAX_DISPLAY_NAME_LENGTH - 3) + " 10", distinctDisplayName(long, taken))

        val emojis = "🎉".repeat(MAX_DISPLAY_NAME_LENGTH / 2)
        assertEquals("🎉".repeat(MAX_DISPLAY_NAME_LENGTH / 2 - 1) + " 2", distinctDisplayName(emojis, listOf(emojis)))
    }
}
