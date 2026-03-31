package com.example.ingredient

import android.util.Log
import com.google.firebase.database.DatabaseReference
import kotlinx.coroutines.tasks.await

class FirebaseMenuUploader(private val databaseReference: DatabaseReference) {
    private val TAG = "FirebaseMenuUploader"

    /**
     * Upload menu to Firebase under specific restaurant user
     * Structure: users/{userId}/menu/{categoryId}/{dishId}
     */
    suspend fun uploadMenu(
        userId: String,
        menuCategories: List<MenuCategory>
    ): Result<String> {
        return try {
            val menuRef = databaseReference
                .child("users")
                .child(userId)
                .child("menu")

            // Clear existing menu first
            menuRef.removeValue().await()

            var totalDishes = 0

            // Upload each category
            for (category in menuCategories) {
                if (category.dishes.isEmpty()) continue

                val categoryId = sanitizeKey(category.categoryName)
                val categoryRef = menuRef.child(categoryId)

                // Set category name
                categoryRef.child("categoryName").setValue(category.categoryName).await()

                // Upload dishes
                val dishesRef = categoryRef.child("dishes")
                for ((index, dish) in category.dishes.withIndex()) {
                    // Use index-based ID for dish, ensuring unique keys even if dish names are similar
                    val dishId = "dish_${index + 1}"

                    val dishData = mapOf(
                        "name" to dish.name,
                        "description" to dish.description,
                        "allergens" to dish.allergens,
                        "price" to dish.price
                    )

                    dishesRef.child(dishId).setValue(dishData).await()
                    totalDishes++
                }

                Log.d(TAG, "Uploaded category: ${category.categoryName} with ${category.dishes.size} dishes")
            }

            val message = "Successfully uploaded $totalDishes dishes in ${menuCategories.size} categories"
            Log.d(TAG, message)
            Result.success(message)

        } catch (e: Exception) {
            Log.e(TAG, "Error uploading menu to Firebase", e)
            Result.failure(e)
        }
    }

    /**
     * Upload menu with restaurant metadata
     */
    suspend fun uploadMenuWithMetadata(
        userId: String,
        restaurantName: String,
        menuCategories: List<MenuCategory>
    ): Result<String> {
        return try {
            // Upload menu
            val uploadResult = uploadMenu(userId, menuCategories)
            if (uploadResult.isFailure) {
                return uploadResult
            }

            // Add metadata
            val metadataRef = databaseReference
                .child("users")
                .child(userId)
                .child("menuMetadata")

            val metadata = mapOf(
                "restaurantName" to restaurantName,
                "lastUpdated" to System.currentTimeMillis(),
                "totalCategories" to menuCategories.size,
                "totalDishes" to menuCategories.sumOf { it.dishes.size }
            )

            metadataRef.setValue(metadata).await()

            val message = uploadResult.getOrNull() ?: "Menu uploaded successfully"
            Result.success(message)

        } catch (e: Exception) {
            Log.e(TAG, "Error uploading menu metadata", e)
            Result.failure(e)
        }
    }

    /**
     * Sanitize category name to use as Firebase key
     */
    private fun sanitizeKey(key: String): String {
        return key
            .replace("/", "_")
            .replace(".", "_")
            .replace("$", "_")
            .replace("#", "_")
            .replace("[", "_")
            .replace("]", "_")
            .trim()
            .lowercase()
            .replace(" ", "_")
    }

    /**
     * Get menu for a specific restaurant user
     */
    suspend fun getMenu(userId: String): Result<List<MenuCategory>> {
        return try {
            val menuRef = databaseReference
                .child("users")
                .child(userId)
                .child("menu")

            val snapshot = menuRef.get().await()
            val categories = mutableListOf<MenuCategory>()

            for (categorySnapshot in snapshot.children) {
                // Read category name from the node
                val categoryName = categorySnapshot.child("categoryName")
                    .getValue(String::class.java) ?: continue

                val dishes = mutableListOf<MenuItem>()
                val dishesSnapshot = categorySnapshot.child("dishes")

                for (dishSnapshot in dishesSnapshot.children) {
                    val name = dishSnapshot.child("name")
                        .getValue(String::class.java) ?: ""
                    val description = dishSnapshot.child("description")
                        .getValue(String::class.java) ?: ""
                    val allergens = dishSnapshot.child("allergens")
                        .getValue(String::class.java) ?: ""

                    // Safely read and validate price as a string
                    val priceString = dishSnapshot.child("price").getValue(String::class.java) ?: "0.00"
                    val price = priceString.toDoubleOrNull()?.let {
                        String.format("%.2f", it)
                    } ?: "0.00"

                    dishes.add(MenuItem(name, description, allergens, price))
                }

                if (dishes.isNotEmpty()) {
                    categories.add(MenuCategory(categoryName, dishes))
                }
            }

            Log.d(TAG, "Retrieved ${categories.size} categories from Firebase")
            Result.success(categories)

        } catch (e: Exception) {
            Log.e(TAG, "Error retrieving menu from Firebase", e)
            Result.failure(e)
        }
    }
}