package com.example.rabiot;
// Add this class to your project
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.util.Log;
import com.google.firebase.storage.StorageReference;
import java.io.File;
import java.util.LinkedList;
import java.util.Queue;

public class UploadQueueManager {
    private static final String TAG = UploadQueueManager.class.getSimpleName();
    private final Context context;
    private final StorageReference storageReference;
    private final Queue<UploadTask> uploadQueue = new LinkedList<>();
    private final MainActivity mainActivity;
    private boolean isUploading = false;

    public interface UploadCallback {
        void onSuccess(String fileName);
        void onFailure(String fileName, Exception exception);
    }

    public static class UploadTask {
        public File file;
        public String storagePath;
        public UploadCallback callback;
        public String fileType; // "csv" or "video"

        public UploadTask(File file, String storagePath, String fileType, UploadCallback callback) {
            this.file = file;
            this.storagePath = storagePath;
            this.fileType = fileType;
            this.callback = callback;
        }
    }

    public UploadQueueManager(Context context, StorageReference storageReference, MainActivity mainActivity) {
        this.context = context;
        this.storageReference = storageReference;
        this.mainActivity = mainActivity;
    }

    /**
     * Add a file to the upload queue
     */
    public void queueFileUpload(File file, String storagePath, String fileType, UploadCallback callback) {
        if (!file.exists()) {
            Log.w(TAG, "File does not exist: " + file.getAbsolutePath());
            if (callback != null) {
                callback.onFailure(file.getName(), new Exception("File not found"));
            }
            return;
        }

        UploadTask task = new UploadTask(file, storagePath, fileType, callback);
        uploadQueue.add(task);
        Log.d(TAG, "File queued for upload: " + file.getName() + " (Queue size: " + uploadQueue.size() + ")");

        // Try to process queue immediately
        processQueue();
    }

    /**
     * Check internet connectivity
     */
    private boolean isInternetAvailable() {
        try {
            ConnectivityManager connectivityManager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);

            if (connectivityManager != null) {
                NetworkInfo networkInfo = connectivityManager.getActiveNetworkInfo();
                return networkInfo != null && networkInfo.isConnected();
            }
        } catch (Exception e) {
            Log.e(TAG, "Error checking internet", e);
        }
        return false;
    }

    /**
     * Process the upload queue
     */
    public synchronized void processQueue() {
        if (isUploading || uploadQueue.isEmpty()) {
            if (!isUploading && !uploadQueue.isEmpty()) {
                Log.d(TAG, "Queue has " + uploadQueue.size() + " items waiting for internet");
            }
            return;
        }

        if (!isInternetAvailable()) {
            Log.w(TAG, "No internet connection. Queue size: " + uploadQueue.size());
            mainActivity.runOnUiThread(() ->
                    Utils.toast(context, "No internet. " + uploadQueue.size() + " file(s) queued for upload"));
            return;
        }

        isUploading = true;
        UploadTask task = uploadQueue.peek();

        Log.d(TAG, "Starting upload: " + task.file.getName());

        uploadFileToFirebase(task.file, task.storagePath, task.fileType, success -> {
            uploadQueue.poll(); // Remove from queue after attempt

            if (success) {
                Log.d(TAG, "Upload successful: " + task.file.getName());
                deleteFile(task.file);

                if (task.callback != null) {
                    task.callback.onSuccess(task.file.getName());
                }

                mainActivity.runOnUiThread(() ->
                        Utils.toast(context, "✓ " + task.fileType.toUpperCase() + " uploaded & deleted"));
            } else {
                Log.w(TAG, "Upload failed: " + task.file.getName() + " - retrying later");
                if (task.callback != null) {
                    task.callback.onFailure(task.file.getName(),
                            new Exception("Upload failed"));
                }
                mainActivity.runOnUiThread(() ->
                        Utils.toast(context, "✗ " + task.fileType + " upload failed. Retrying..."));
            }

            isUploading = false;
            // Hide progress bar and continue with next file
            mainActivity.hideUploadProgress();
            processQueue();
        });
    }

    /**
     * Upload file to Firebase
     */
    private void uploadFileToFirebase(File file, String storagePath, String fileType,
                                      java.util.function.Consumer<Boolean> callback) {
        StorageReference fileRef = storageReference.child(storagePath);

        fileRef.putFile(android.net.Uri.fromFile(file))
                .addOnSuccessListener(taskSnapshot -> {
                    Log.d(TAG, fileType + " uploaded successfully: " + file.getName());
                    callback.accept(true);
                })
                .addOnFailureListener(exception -> {
                    Log.e(TAG, fileType + " upload failed: " + file.getName(), exception);
                    callback.accept(false);
                })
                .addOnProgressListener(snapshot -> {
                    long bytesTransferred = snapshot.getBytesTransferred();
                    long totalBytes = snapshot.getTotalByteCount();
                    int progress = (int) ((bytesTransferred * 100) / totalBytes);

                    Log.d(TAG, String.format("%s upload progress: %d%%", fileType, progress));

                    // Only show progress bar for video uploads
                    if (fileType.equals("video")) {
                        mainActivity.showUploadProgress(progress, file.getName());
                    }
                });
    }

    /**
     * Delete file after successful upload
     */
    private void deleteFile(File file) {
        try {
            if (file.exists() && file.delete()) {
                Log.d(TAG, "File deleted: " + file.getName());
            } else {
                Log.w(TAG, "Failed to delete file: " + file.getName());
            }
        } catch (Exception e) {
            Log.e(TAG, "Error deleting file: " + file.getName(), e);
        }
    }

    /**
     * Get current queue size
     */
    public int getQueueSize() {
        return uploadQueue.size();
    }

    /**
     * Clear the queue
     */
    public void clearQueue() {
        uploadQueue.clear();
        Log.d(TAG, "Upload queue cleared");
    }
}