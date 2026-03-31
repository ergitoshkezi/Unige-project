package com.example.rabiot;


import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageReference;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class ResumableUploadQueue {
    private static final String TAG = "ResumableUploadQueue";
    private FirebaseStorage firebaseStorage;
    private SharedPreferences prefs;
    private static final int CHUNK_SIZE = 5 * 1024 * 1024; // 5MB chunks
    private Context context;

    public ResumableUploadQueue(Context context) {
        this.context = context;
        this.firebaseStorage = FirebaseStorage.getInstance();
        this.prefs = context.getSharedPreferences("rabiot_upload_queue", Context.MODE_PRIVATE);
    }

    /**
     * Queue a large file for resumable chunked upload
     */
    public void queueLargeFileUpload(File file, String storagePath) {
        if (!file.exists()) {
            Log.e(TAG, "File does not exist: " + file.getAbsolutePath());
            return;
        }

        String uploadId = UUID.randomUUID().toString();
        long fileSize = file.length();
        int totalChunks = (int) Math.ceil((double) fileSize / CHUNK_SIZE);

        SharedPreferences.Editor editor = prefs.edit();
        editor.putString(uploadId + "_file", file.getAbsolutePath());
        editor.putString(uploadId + "_path", storagePath);
        editor.putLong(uploadId + "_size", fileSize);
        editor.putInt(uploadId + "_totalChunks", totalChunks);
        editor.putInt(uploadId + "_chunk", 0);
        editor.putLong(uploadId + "_timestamp", System.currentTimeMillis());
        editor.apply();

        Log.d(TAG, "Upload queued: " + uploadId);
        Log.d(TAG, "File: " + file.getName() + " (" + (fileSize / 1024 / 1024) + "MB)");
        Log.d(TAG, "Total chunks: " + totalChunks);

        // Start uploading immediately
        resumeUpload(uploadId);
    }

    /**
     * Resume a specific upload by ID
     */
    public void resumeUpload(String uploadId) {
        String filePath = prefs.getString(uploadId + "_file", null);
        String storagePath = prefs.getString(uploadId + "_path", null);
        int startChunk = prefs.getInt(uploadId + "_chunk", 0);
        int totalChunks = prefs.getInt(uploadId + "_totalChunks", 0);
        long fileSize = prefs.getLong(uploadId + "_size", 0);

        if (filePath == null || storagePath == null || totalChunks == 0) {
            Log.w(TAG, "Invalid upload state for ID: " + uploadId);
            return;
        }

        File file = new File(filePath);
        if (!file.exists()) {
            Log.e(TAG, "File no longer exists: " + filePath);
            clearUploadRecord(uploadId);
            return;
        }

        Log.d(TAG, "Resuming upload: " + uploadId);
        Log.d(TAG, "Progress: chunk " + startChunk + " of " + totalChunks);

        uploadChunkSequence(file, storagePath, uploadId, startChunk, totalChunks);
    }

    /**
     * Upload chunks sequentially
     */
    private void uploadChunkSequence(File file, String storagePath, String uploadId,
                                     int chunkIndex, int totalChunks) {
        if (chunkIndex >= totalChunks) {
            // All chunks uploaded successfully
            Log.d(TAG, "Upload complete: " + uploadId);
            clearUploadRecord(uploadId);
            return;
        }

        try {
            byte[] chunk = readChunk(file, chunkIndex);
            String chunkPath = storagePath + ".chunk_" + chunkIndex;

            StorageReference chunkRef = firebaseStorage.getReference(chunkPath);

            Log.d(TAG, "Uploading chunk " + (chunkIndex + 1) + " of " + totalChunks +
                    " (" + (chunk.length / 1024) + "KB)");

            chunkRef.putBytes(chunk)
                    .addOnSuccessListener(task -> {
                        int percentComplete = (int) ((chunkIndex + 1) * 100 / totalChunks);
                        Log.d(TAG, "Chunk " + (chunkIndex + 1) + "/" + totalChunks +
                                " uploaded successfully (" + percentComplete + "%)");

                        // Update progress in SharedPreferences
                        prefs.edit().putInt(uploadId + "_chunk", chunkIndex + 1).apply();

                        // Upload next chunk
                        uploadChunkSequence(file, storagePath, uploadId, chunkIndex + 1, totalChunks);
                    })
                    .addOnFailureListener(e -> {
                        Log.e(TAG, "Chunk " + (chunkIndex + 1) + " failed: " + e.getMessage());
                        Log.d(TAG, "Upload paused. Will retry on next network availability.");
                        // Upload will be retried when network is available
                    });

        } catch (IOException e) {
            Log.e(TAG, "Error reading chunk " + chunkIndex, e);
        }
    }

    /**
     * Read a specific chunk from file
     */
    private byte[] readChunk(File file, int chunkIndex) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        byte[] chunk = new byte[CHUNK_SIZE];

        long offset = (long) chunkIndex * CHUNK_SIZE;
        raf.seek(offset);
        int bytesRead = raf.read(chunk);
        raf.close();

        if (bytesRead < CHUNK_SIZE) {
            byte[] smallerChunk = new byte[bytesRead];
            System.arraycopy(chunk, 0, smallerChunk, 0, bytesRead);
            return smallerChunk;
        }
        return chunk;
    }

    /**
     * Resume all pending uploads (call when network becomes available)
     */
    public void resumeAllPendingUploads() {
        Map<String, ?> allPrefs = prefs.getAll();
        Set<String> uploadIds = new HashSet<>();

        // Find all upload IDs
        for (String key : allPrefs.keySet()) {
            if (key.endsWith("_file")) {
                String uploadId = key.replace("_file", "");
                uploadIds.add(uploadId);
            }
        }

        if (uploadIds.isEmpty()) {
            Log.d(TAG, "No pending uploads to resume");
            return;
        }

        Log.d(TAG, "Resuming " + uploadIds.size() + " pending uploads");

        for (String uploadId : uploadIds) {
            resumeUpload(uploadId);
        }
    }

    /**
     * Get number of pending uploads
     */
    public int getPendingUploadCount() {
        Map<String, ?> allPrefs = prefs.getAll();
        Set<String> uploadIds = new HashSet<>();

        for (String key : allPrefs.keySet()) {
            if (key.endsWith("_file")) {
                uploadIds.add(key.replace("_file", ""));
            }
        }

        return uploadIds.size();
    }

    /**
     * Get detailed status of a specific upload
     */
    public UploadStatus getUploadStatus(String uploadId) {
        String filePath = prefs.getString(uploadId + "_file", null);

        if (filePath == null) {
            return null;
        }

        int currentChunk = prefs.getInt(uploadId + "_chunk", 0);
        int totalChunks = prefs.getInt(uploadId + "_totalChunks", 0);
        long fileSize = prefs.getLong(uploadId + "_size", 0);
        long timestamp = prefs.getLong(uploadId + "_timestamp", 0);

        String fileName = new File(filePath).getName();
        int percentComplete = totalChunks > 0 ? (currentChunk * 100) / totalChunks : 0;

        return new UploadStatus(uploadId, fileName, currentChunk, totalChunks,
                fileSize, percentComplete, timestamp);
    }

    /**
     * Cancel an upload and remove it from queue
     */
    public void cancelUpload(String uploadId) {
        clearUploadRecord(uploadId);
        Log.d(TAG, "Upload cancelled: " + uploadId);
    }

    /**
     * Clear upload record from SharedPreferences
     */
    private void clearUploadRecord(String uploadId) {
        SharedPreferences.Editor editor = prefs.edit();
        editor.remove(uploadId + "_file");
        editor.remove(uploadId + "_path");
        editor.remove(uploadId + "_size");
        editor.remove(uploadId + "_chunk");
        editor.remove(uploadId + "_totalChunks");
        editor.remove(uploadId + "_timestamp");
        editor.apply();
    }

    /**
     * Inner class for upload status information
     */
    public static class UploadStatus {
        public String uploadId;
        public String fileName;
        public int currentChunk;
        public int totalChunks;
        public long fileSize;
        public int percentComplete;
        public long timestampMs;

        public UploadStatus(String uploadId, String fileName, int currentChunk,
                            int totalChunks, long fileSize, int percentComplete,
                            long timestampMs) {
            this.uploadId = uploadId;
            this.fileName = fileName;
            this.currentChunk = currentChunk;
            this.totalChunks = totalChunks;
            this.fileSize = fileSize;
            this.percentComplete = percentComplete;
            this.timestampMs = timestampMs;
        }

        @Override
        public String toString() {
            return fileName + " - " + percentComplete + "% (" + currentChunk + "/" + totalChunks + " chunks)";
        }
    }
}