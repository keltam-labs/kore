@file:Suppress("ktlint:standard:package-name")

package com.mi_empresa.app.features.notes.data.repository

import com.keltam.kore.Repository
import com.mi_empresa.app.features.notes.domain.repository.NotesRepository

// kore:test repository
@Repository
class NotesRepositoryImpl : NotesRepository {
    private val items = mutableListOf<String>()

    override fun list(): List<String> = items.toList()

    override fun add(text: String) {
        items.add(element = text)
    }
}
