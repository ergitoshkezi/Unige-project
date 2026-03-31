package com.example.trainhourse

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.trainhourse.databinding.ActivityHomeBinding
import com.google.zxing.BarcodeFormat
import com.google.zxing.WriterException
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONException
import org.json.JSONObject

class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private var email: String = ""
    private var password: String = ""
    private var userId: String = ""

    // Launcher to receive result from ProfileActivity
    private val profileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            // Update local data with changes made in ProfileActivity
            val data = result.data
            email = data?.getStringExtra("email") ?: email
            password = data?.getStringExtra("password") ?: password
            userId = data?.getStringExtra("userId") ?: userId

            // Refresh UI
            binding.userInfoTextView.text = "Logged in as: $email\nUser ID: $userId"
            generateQRCode()

            Toast.makeText(this, "Profile updated!", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Get user data from intent
        email = intent.getStringExtra("email") ?: ""
        password = intent.getStringExtra("password") ?: ""
        userId = intent.getStringExtra("userId") ?: ""

        // Display user info
        binding.userInfoTextView.text = "Logged in as: $email\nUser ID: $userId"

        binding.generateQRButton.setOnClickListener {
            generateQRCode()
        }

        binding.editProfileButton.setOnClickListener {
            val intent = Intent(this, ProfileActivity::class.java).apply {
                putExtra("email", email)
                putExtra("password", password)
                putExtra("userId", userId)
            }
            profileLauncher.launch(intent)
        }

        binding.logoutButton.setOnClickListener {
            val intent = Intent(this, LoginActivity::class.java)
            startActivity(intent)
            finish()
        }

        // Auto-generate QR code on activity creation
        generateQRCode()
    }

    private fun generateQRCode() {
        try {
            // Create JSON object with email and password
            val jsonObject = JSONObject().apply {
                put("email", email)
                put("password", password)
            }

            val qrCodeData = jsonObject.toString()

            // Generate QR Code
            val qrCodeWriter = QRCodeWriter()
            val bitMatrix = qrCodeWriter.encode(qrCodeData, BarcodeFormat.QR_CODE, 512, 512)

            val width = bitMatrix.width
            val height = bitMatrix.height
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)

            for (x in 0 until width) {
                for (y in 0 until height) {
                    bitmap.setPixel(x, y, if (bitMatrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }

            // Display QR code
            binding.qrCodeImageView.setImageBitmap(bitmap)

        } catch (e: JSONException) {
            Toast.makeText(this, "Error creating JSON: ${e.message}", Toast.LENGTH_SHORT).show()
        } catch (e: WriterException) {
            Toast.makeText(this, "Error generating QR Code: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}