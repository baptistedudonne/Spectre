package fr.spectre.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

internal actual fun platformHttpClient() = HttpClient(Darwin) { expectSuccess = true }
