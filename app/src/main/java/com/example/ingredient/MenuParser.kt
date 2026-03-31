package com.example.ingredient

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

data class MenuItem(
    val name: String = "",
    val description: String = "",
    val allergens: String = "",
    val price: String = ""
)

data class MenuCategory(
    val categoryName: String = "",
    val dishes: List<MenuItem> = emptyList()
)

class MenuParser {
    private val TAG = "MenuParser"

    /**
     * Parse the LLM response text file and convert to structured menu data
     */
    fun parseMenuText(menuText: String): List<MenuCategory> {
        val categories = mutableMapOf<String, MutableList<MenuItem>>()

        try {
            // Split by parts (=== PARTE N ===)
            val parts = menuText.split("=== PARTE")
                .filter { it.isNotBlank() }

            for (part in parts) {
                // Extract JSON from each part
                val jsonContent = extractJsonFromPart(part)

                if (jsonContent != null) {
                    parseJsonContent(jsonContent, categories)
                }
            }

            Log.d(TAG, "Parsed ${categories.size} categories")

        } catch (e: Exception) {
            Log.e(TAG, "Error parsing menu text", e)
        }

        // Convert map to list of MenuCategory
        return categories.map { (categoryName, dishes) ->
            MenuCategory(categoryName, dishes)
        }.sortedBy { it.categoryName }
    }

    /**
     * Extract JSON content from a part of the text, now strictly looking for a JSON array [ ]
     */
    private fun extractJsonFromPart(part: String): String? {
        // Remove any markdown blocks or descriptive text before looking for JSON
        val cleanedPart = part.substringAfter("```json", part).substringBeforeLast("```", part).trim()

        return try {
            // Find JSON between [ and ] (we expect an array now)
            val jsonArrayStart = cleanedPart.indexOf('[')

            if (jsonArrayStart == -1) {
                return null
            }

            val jsonArrayEnd = cleanedPart.lastIndexOf(']')

            if (jsonArrayStart != -1 && jsonArrayEnd != -1 && jsonArrayEnd > jsonArrayStart) {
                // Include surrounding [ and ]
                cleanedPart.substring(jsonArrayStart, jsonArrayEnd + 1)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting JSON", e)
            null
        }
    }

    /**
     * Parse JSON content, now strictly expecting an Array
     */
    private fun parseJsonContent(
        jsonContent: String,
        categories: MutableMap<String, MutableList<MenuItem>>
    ) {
        try {
            // Only try parsing as array since prompt is standardized
            val jsonArray = JSONArray(jsonContent)
            parseJsonArray(jsonArray, categories)

        } catch (e: Exception) {
            Log.e(TAG, "Error parsing JSON content as array (or invalid JSON)", e)
        }
    }

    /**
     * Parse JSON array format (standardized LLM output)
     */
    private fun parseJsonArray(
        jsonArray: JSONArray,
        categories: MutableMap<String, MutableList<MenuItem>>
    ) {
        for (i in 0 until jsonArray.length()) {
            val item = jsonArray.getJSONObject(i)

            val category = item.optString("Categoria", "Other").trim()
            val name = item.optString("Piatti", "").trim()
            val description = item.optString("Descrizione/Ingredienti/Extra", "").trim()
            val allergens = item.optString("Allergeni", "").trim()
            val price = cleanPrice(item.optString("Prezzo", "0"))

            // Only add if there is a name AND the price is not default (0.00)
            if (name.isNotEmpty() && price != "0.00") {
                val menuItem = MenuItem(name, description, allergens, price)
                categories.getOrPut(category) { mutableListOf() }.add(menuItem)
            }
        }
    }

    // The parseJsonObject function has been removed.

    /**
     * Clean and normalize price strings
     */
    private fun cleanPrice(price: String): String {
        return try {
            // Remove currency symbols and clean
            val cleaned = price
                .replace("€", "")
                .replace(",", ".")
                .trim()

            // Try to parse as number to validate
            val priceValue = cleaned.toDoubleOrNull() ?: 0.0

            // Format consistently
            String.format("%.2f", priceValue)
        } catch (e: Exception) {
            "0.00"
        }
    }
}