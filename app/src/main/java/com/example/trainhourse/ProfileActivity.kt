package com.example.trainhourse

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.trainhourse.databinding.ActivityProfileBinding
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener

class ProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProfileBinding
    private lateinit var databaseReference: DatabaseReference
    private lateinit var currentUserId: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Initialize Firebase
        databaseReference = FirebaseDatabase.getInstance("https://rabiotv01-default-rtdb.firebaseio.com/")
            .getReference("Users")

        // Get current user data passed from HomeActivity
        currentUserId = intent.getStringExtra("userId") ?: ""
        val currentEmail = intent.getStringExtra("email") ?: ""
        val currentPassword = intent.getStringExtra("password") ?: ""

        // Pre-fill fields with current values
        binding.userIdEditText.setText(currentUserId)
        binding.emailEditText.setText(currentEmail)
        // Password left blank intentionally

        binding.saveButton.setOnClickListener {
            saveChanges(currentPassword)
        }

        binding.backButton.setOnClickListener {
            finish()
        }
    }

    private fun saveChanges(currentPassword: String) {
        val newUserId = binding.userIdEditText.text.toString().trim()
        val newEmail = binding.emailEditText.text.toString().trim()
        val newPassword = binding.newPasswordEditText.text.toString().trim()

        // Validation
        if (newUserId.isEmpty()) {
            binding.userIdEditText.error = "User ID cannot be empty"
            return
        }

        if (newEmail.isEmpty()) {
            binding.emailEditText.error = "Email cannot be empty"
            return
        }

        // Use current password if new one is blank
        val passwordToSave = if (newPassword.isEmpty()) currentPassword else newPassword

        // If userId changed, we need to delete old node and create new one
        if (newUserId != currentUserId) {
            // Check if new userId already exists
            databaseReference.child(newUserId).addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (snapshot.exists()) {
                        Toast.makeText(this@ProfileActivity, "User ID already taken", Toast.LENGTH_SHORT).show()
                    } else {
                        // Create new node with new userId
                        val updatedUser = User(newUserId, newEmail, passwordToSave)
                        databaseReference.child(newUserId).setValue(updatedUser)
                            .addOnCompleteListener { task ->
                                if (task.isSuccessful) {
                                    // Delete old node
                                    databaseReference.child(currentUserId).removeValue()
                                        .addOnCompleteListener {
                                            Toast.makeText(
                                                this@ProfileActivity,
                                                "Profile updated successfully!",
                                                Toast.LENGTH_SHORT
                                            ).show()

                                            // Pass updated info back to HomeActivity
                                            val resultIntent = intent
                                            resultIntent.putExtra("email", newEmail)
                                            resultIntent.putExtra("password", passwordToSave)
                                            resultIntent.putExtra("userId", newUserId)
                                            setResult(RESULT_OK, resultIntent)
                                            finish()
                                        }
                                } else {
                                    Toast.makeText(this@ProfileActivity, "Update failed", Toast.LENGTH_SHORT).show()
                                }
                            }
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    Toast.makeText(this@ProfileActivity, "Error: ${error.message}", Toast.LENGTH_SHORT).show()
                }
            })
        } else {
            // Same userId - just update the fields
            val updatedUser = User(newUserId, newEmail, passwordToSave)
            databaseReference.child(currentUserId).setValue(updatedUser)
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        Toast.makeText(
                            this@ProfileActivity,
                            "Profile updated successfully!",
                            Toast.LENGTH_SHORT
                        ).show()

                        // Pass updated info back to HomeActivity
                        val resultIntent = intent
                        resultIntent.putExtra("email", newEmail)
                        resultIntent.putExtra("password", passwordToSave)
                        resultIntent.putExtra("userId", newUserId)
                        setResult(RESULT_OK, resultIntent)
                        finish()
                    } else {
                        Toast.makeText(this@ProfileActivity, "Update failed", Toast.LENGTH_SHORT).show()
                    }
                }
        }
    }
}
