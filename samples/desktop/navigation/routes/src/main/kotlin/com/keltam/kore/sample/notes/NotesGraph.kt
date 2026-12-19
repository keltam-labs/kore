package com.keltam.kore.sample.notes

import com.keltam.kore.navigation.KoreGraph
import com.keltam.kore.navigation.KoreShellKey
import com.keltam.kore.navigation.SlideHorizontal

object NotesShell : KoreShellKey

object NotesGraph : KoreGraph(
    shell = NotesShell,
    transition = SlideHorizontal,
)
