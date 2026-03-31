package com.example.rabiot;


import android.content.Context;
import android.net.ConnectivityManager;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.storage.StorageReference;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

public class ChunkedUploadManager {
    private static final String TAG = "ChunkedUploadManager";
    private static final long CHUNK_SIZE = 5 * 1024 * 1024; // 5MB chunks
    private final StorageReference storageReference;
    private final Context context;

    public interface UploadProgressListener {
        void onProgress(long bytesUploaded, long totalBytes);
        void onSuccess(String filePath);
        void onFailure(Exception exception);
    }

    public ChunkedUploadManager(StorageReference storageReference, Context context) {
        this.storageReference = storageReference;
        this.context = context;
    }

    /**
     * Upload large video file in chunks with automatic retry
     */
    public void uploadLargeVideoInChunks(File videoFile, String destinationPath,
                                         UploadProgressListener listener) {
        if (!videoFile.exists()) {
            listener.onFailure(new Exception("File not found: " + videoFile.getAbsolutePath()));
            return;
        }

        new Thread(() -> {
            try {
                long fileSize = videoFile.length();
                long totalChunks = (fileSize + CHUNK_SIZE - 1) / CHUNK_SIZE;
                long uploadedBytes = 0;

                Log.d(TAG, "Starting chunked upload: " + videoFile.getName() +
                        " (" + (fileSize / (1024 * 1024)) + "MB in " + totalChunks + " chunks)");

                for (long chunkIndex = 0; chunkIndex < totalChunks; chunkIndex++) {
                    // Check network before each chunk
                    if (!isNetworkAvailable()) {
                        throw new Exception("Network unavailable during upload at chunk " + (chunkIndex + 1));
                    }

                    long chunkStart = chunkIndex * CHUNK_SIZE;
                    long chunkEnd = Math.min(chunkStart + CHUNK_SIZE, fileSize);
                    long chunkActualSize = chunkEnd - chunkStart;

                    Log.d(TAG, "Reading chunk " + (chunkIndex + 1) + "/" + totalChunks);
                    byte[] chunkData = readFileChunk(videoFile, chunkStart, chunkActualSize);

                    // Retry logic for each chunk (up to 3 attempts)
                    boolean uploadSuccess = false;
                    for (int attempt = 0; attempt < 3; attempt++) {
                        try {
                            Log.d(TAG, "Uploading chunk " + (chunkIndex + 1) + "/" + totalChunks +
                                    " (attempt " + (attempt + 1) + "/3)");

                            uploadChunk(videoFile, destinationPath, chunkIndex, totalChunks, chunkData);
                            uploadedBytes += chunkActualSize;
                            uploadSuccess = true;

                            // Report progress
                            listener.onProgress(uploadedBytes, fileSize);
                            Log.d(TAG, "Chunk " + (chunkIndex + 1) + "/" + totalChunks +
                                    " uploaded (" + (uploadedBytes * 100 / fileSize) + "%)");
                            break;
                        } catch (Exception e) {
                            Log.w(TAG, "Chunk upload failed (attempt " + (attempt + 1) + "/3): " + e.getMessage());
                            if (attempt == 2) {
                                throw new Exception("Failed to upload chunk " + chunkIndex + " after 3 attempts", e);
                            }
                            // Exponential backoff
                            try {
                                Thread.sleep(2000L * (attempt + 1));
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                            }
                        }
                    }

                    if (!uploadSuccess) {
                        throw new Exception("Chunk " + chunkIndex + " upload failed permanently");
                    }
                }

                Log.d(TAG, "All chunks uploaded successfully!");
                listener.onSuccess(destinationPath);

            } catch (Exception e) {
                Log.e(TAG, "Chunked upload failed", e);
                listener.onFailure(e);
            }
        }).start();
    }

    /**
     * Read a specific chunk from file
     */
    private byte[] readFileChunk(File file, long startPosition, long size) throws IOException {
        byte[] chunk = new byte[(int) size];
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            raf.seek(startPosition);
            int bytesRead = raf.read(chunk);
            if (bytesRead != size) {
                throw new IOException("Could not read full chunk. Expected: " + size + ", Got: " + bytesRead);
            }
        }
        return chunk;
    }

    /**
     * Upload individual chunk to Firebase
     */
    private void uploadChunk(File originalFile, String destinationPath, long chunkIndex,
                             long totalChunks, byte[] chunkData) throws Exception {
        String chunkPath = destinationPath.replace(".mp4", "") +
                "_chunk_" + String.format("%06d", chunkIndex) + "_of_" + totalChunks;

        Log.d(TAG, "Uploading to path: " + chunkPath + " (" + (chunkData.length / (1024 * 1024)) + "MB)");

        StorageReference chunkRef = storageReference.child(chunkPath);
        Tasks.await(chunkRef.putBytes(chunkData));

        Log.d(TAG, "Chunk uploaded to: " + chunkPath);
    }

    /**
     * Check network availability
     */
    private boolean isNetworkAvailable() {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null) {
            android.net.NetworkInfo activeNetwork = cm.getActiveNetworkInfo();
            return activeNetwork != null && activeNetwork.isConnectedOrConnecting();
        }
        return false;
    }

    /**
     * Get chunk size (useful for testing or UI display)
     */
    public long getChunkSize() {
        return CHUNK_SIZE;
    }

    /**
     * Calculate total chunks needed for a file
     */
    public long calculateTotalChunks(long fileSize) {
        return (fileSize + CHUNK_SIZE - 1) / CHUNK_SIZE;
    }
}