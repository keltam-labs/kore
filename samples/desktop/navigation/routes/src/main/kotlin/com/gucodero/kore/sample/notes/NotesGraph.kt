package com.gucodero.kore.sample.notes

import com.gucodero.kore.navigation.KoreGraph
import com.gucodero.kore.navigation.KoreShellKey
import com.gucodero.kore.navigation.SlideHorizontal

object NotesShell : KoreShellKey
object NotesGraph : KoreGraph(shell = NotesShell, transition = SlideHorizontal)
