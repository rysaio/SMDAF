package com.smdaf.app.agent.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

interface AgentToolProvider {
    suspend fun definitions(): JsonArray
    suspend fun call(name: String, arguments: JsonObject): JsonElement
    suspend fun getContext(): JsonObject
}

class ToolException(
    val errorCode: String,
    override val message: String,
) : Exception(message)

