package com.example.ingredient

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class LLMApiClient(private val apiKey: String) {

    private val apiUrl = "https://api.siemens.com/llm/v1/chat/completions"
    private val TAG = "LLMApiClient"

    /**
     * Send text to LLM and get structured menu response
     * NOW SENDS ALL TEXT IN A SINGLE REQUEST
     */
    suspend fun processMenuText(
        menuText: String,
        temperature: Double = 0.1,
        maxTokens: Int = 4096  // Increased for complete responses
    ): String = withContext(Dispatchers.IO) {
        try {
            // Clean the text but keep it together
            val cleanedText = menuText
                .replace("\n\n+".toRegex(), "\n")
                .replace("[ ]{2,}".toRegex(), " ")
                .trim()

            Log.d(TAG, "Processing full menu text (${cleanedText.length} chars)")

            // Check if text is too large (> 6000 chars)
            if (cleanedText.length > 6000) {
                Log.w(TAG, "Text is very large (${cleanedText.length} chars), splitting into chunks")
                return@withContext processInChunks(cleanedText, temperature, maxTokens)
            }

            // Single API call with all text
            val prompt = """
                Questo è il contenuto del Menu di un Ristorante/Pizzeria: 
                $cleanedText

                DEVI restituire il risultato SOLO in formato JSON valido.
                NON aggiungere testo, spiegazioni, commenti o markdown (niente ```json).
                L’output deve essere SOLO un array contenente gli elementi del menu.

                🔥 REGOLE IMPORTANTISSIME PER LE CATEGORIE:
                • NON usare testo tagliato come categoria (es: "Risto", "Rist", "Res", "Piz", "Pi", "Rol", "Cap", ecc.).
                • NON inventare categorie nuove che non sono chiaramente sezioni del menu.
                • Se la categoria non è chiaramente riconoscibile → usa la categoria: "Menu"
                • Se la categoria è troppo breve (< 3 caratteri) → usa "Menu"
                • Se il testo della categoria è ambiguo, incompleto o proviene da un ritaglio → usa "Menu"

                🔥 Categorie valide sono SOLO se esplicitamente presenti nel menu, es.:
                "Antipasti", "Primi", "Secondi", "Dolci", "Pizze", "Pinsa", "Carne", "Contorni", ecc.
                Descrizione o Ingredienti ci devono sempre essere.
                Devi riorganizzare il contenuto in JSON usando questa struttura ESATTA per ogni piatto:

                [ // INIZIA CON ARRAY
                {
                  "Categoria": "string",
                  "Piatti": "string",
                  "Descrizione/Ingredienti/Extra": "string",
                  "Allergeni": "string",
                  "Prezzo": "string"
                },
                // ... altri piatti
                ] // FINISCE CON ARRAY

                Se mancano informazioni → lascia una stringa vuota "".

                "Prezzo" SEMPRE nel formato "0.00"
                Gli allergeni vengono dai numeri tra asterischi.

                RITORNA ORA SOLO IL JSON. Nient'altro.
            """.trimIndent()

            val response = invokeAPI(prompt, temperature, maxTokens)

            if (response.contains("\"error\"")) {
                Log.e(TAG, "Error in API response: $response")
                return@withContext response
            }

            response

        } catch (e: Exception) {
            Log.e(TAG, "Error processing menu text", e)
            """{"error": "Failed to process menu: ${e.message}"}"""
        }
    }

    /**
     * Fallback: process in chunks only if text is extremely large
     */
    private suspend fun processInChunks(
        menuText: String,
        temperature: Double,
        maxTokens: Int
    ): String {
        val chunks = splitTextNoOverlap(menuText, maxChunkSize = 2500)
        Log.d(TAG, "Split into ${chunks.size} chunks")

        val responses = mutableListOf<String>()

        for ((index, chunk) in chunks.withIndex()) {
            Log.d(TAG, "Processing chunk ${index + 1}/${chunks.size}")

            val prompt = """
                Questo è la parte ${index + 1} di ${chunks.size} del contenuto del Menu di un Ristorante/Pizzeria: 
                $chunk
                
                La richiesta è: riorganizza questa parte del menu in una tabella chiara con Categoria, Piatti, descrizione/ingredienti/extra, Allergeni e Prezzo. 
                Interpreta i numeri tra asterischi come allergeni. 
                Ritorna il risultato in formato json
            """.trimIndent()

            val response = invokeAPI(prompt, temperature, maxTokens)

            if (response.contains("\"error\"")) {
                Log.e(TAG, "Error in chunk ${index + 1}: $response")
                responses.add(response)
                break // Stop on first error
            }

            responses.add(response)
        }

        return if (responses.size == 1) {
            responses[0]
        } else {
            responses.mapIndexed { index, text ->
                "=== PARTE ${index + 1} ===\n$text"
            }.joinToString("\n\n")
        }
    }

    /**
     * Make API call to Siemens LLM with increased timeout
     */
    private fun invokeAPI(
        message: String,
        temperature: Double = 0.1,
        maxTokens: Int = 4096
    ): String {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(apiUrl)
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"

            // Set headers
            connection.setRequestProperty("accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
            connection.setRequestProperty("Content-Type", "application/json")

            connection.doOutput = true
            // INCREASED TIMEOUTS - Key fix!
            connection.connectTimeout = 90000  // 90 seconds (was 30)
            connection.readTimeout = 90000     // 90 seconds (was 30)

            // Build request payload
            val payload = JSONObject().apply {
                put("model", "mistral-7b-instruct")
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", message)
                    })
                })
                put("temperature", temperature)
                put("max_tokens", maxTokens)
            }

            Log.d(TAG, "Sending request to: $apiUrl")
            Log.d(TAG, "Message length: ${message.length} chars")
            Log.d(TAG, "Max tokens: $maxTokens")

            // Send request
            OutputStreamWriter(connection.outputStream).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            // Read response
            val responseCode = connection.responseCode
            Log.d(TAG, "Response code: $responseCode")

            if (responseCode == HttpURLConnection.HTTP_OK) {
                val response = BufferedReader(InputStreamReader(connection.inputStream)).use { reader ->
                    reader.readText()
                }

                Log.d(TAG, "Response received: ${response.take(200)}...")

                // Parse response
                val jsonResponse = JSONObject(response)
                val content = jsonResponse
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()

                Log.d(TAG, "Extracted content length: ${content.length} chars")
                return content

            } else {
                val errorStream = connection.errorStream
                val errorResponse = if (errorStream != null) {
                    BufferedReader(InputStreamReader(errorStream)).use { it.readText() }
                } else {
                    "No error details available"
                }
                Log.e(TAG, "API Error ($responseCode): $errorResponse")
                return """{"error": "API returned error code $responseCode: $errorResponse"}"""
            }

        } catch (e: java.net.SocketTimeoutException) {
            Log.e(TAG, "Timeout during API call", e)
            return """{"error": "Request timed out. The menu might be too large. Try processing a smaller section."}"""
        } catch (e: Exception) {
            Log.e(TAG, "Exception during API call", e)
            e.printStackTrace()
            return """{"error": "API call failed: ${e.message}"}"""
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Split text into chunks (only used as fallback for very large texts)
     */
    private fun splitTextNoOverlap(text: String, maxChunkSize: Int = 2500): List<String> {
        if (text.length <= maxChunkSize) {
            return listOf(text)
        }

        val chunks = mutableListOf<String>()
        val lines = text.split("\n")
        var currentChunk = StringBuilder()

        for (line in lines) {
            if (currentChunk.length + line.length + 1 > maxChunkSize) {
                if (currentChunk.isNotEmpty()) {
                    chunks.add(currentChunk.toString())
                    currentChunk = StringBuilder()
                }
            }
            currentChunk.append(line).append("\n")
        }

        if (currentChunk.isNotEmpty()) {
            chunks.add(currentChunk.toString())
        }

        return chunks
    }
}