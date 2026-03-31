package com.example.rabiot;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;

public class VideoTranscoder {
    private static final String TAG = VideoTranscoder.class.getSimpleName();
    private static final int TIMEOUT_USEC = 10000;
    private static final int VIDEO_BITRATE = 2500000; // 2.5 Mbps
    private static final int VIDEO_FRAME_RATE = 24; // 24 fps instead of 30
    private static final int VIDEO_IFRAME_INTERVAL = 2;

    private Context context;
    private TranscoderCallback callback;
    private volatile boolean isCancelled = false;

    public interface TranscoderCallback {
        void onProgress(int progress);
        void onSuccess(File outputFile);
        void onFailure(Exception exception);
    }

    public VideoTranscoder(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * Transcode video to lower bitrate and resolution
     * @param inputFile Original video file
     * @param outputFile Output file path
     * @param callback Progress and result callback
     */
    public void transcodeVideo(File inputFile, File outputFile, TranscoderCallback callback) {
        this.callback = callback;
        this.isCancelled = false;

        new Thread(() -> {
            try {
                performTranscode(inputFile, outputFile);
            } catch (Exception e) {
                Log.e(TAG, "Transcoding failed", e);
                if (callback != null) {
                    callback.onFailure(e);
                }
            }
        }).start();
    }

    private void performTranscode(File inputFile, File outputFile) throws Exception {
        // Verify input file exists and has content
        if (!inputFile.exists() || inputFile.length() == 0) {
            throw new Exception("Input file does not exist or is empty: " + inputFile.getAbsolutePath());
        }

        Log.d(TAG, "Input file size: " + (inputFile.length() / 1024 / 1024) + " MB");

        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(inputFile.getAbsolutePath());
        } catch (Exception e) {
            Log.e(TAG, "Failed to set data source", e);
            throw new Exception("Failed to read video file: " + e.getMessage());
        }

        MediaFormat videoFormat = null;
        int videoTrackIndex = -1;

        // Find video track
        int trackCount = extractor.getTrackCount();
        Log.d(TAG, "Track count: " + trackCount);

        for (int i = 0; i < trackCount; i++) {
            MediaFormat format = extractor.getTrackFormat(i);
            String mime = format.getString(MediaFormat.KEY_MIME);
            Log.d(TAG, "Track " + i + " mime: " + mime);
            if (mime != null && mime.startsWith("video/")) {
                videoTrackIndex = i;
                videoFormat = format;
                break;
            }
        }

        if (videoTrackIndex == -1 || videoFormat == null) {
            extractor.release();
            throw new Exception("No video track found in input file. Track count: " + trackCount);
        }

        // Get original dimensions
        int origWidth = videoFormat.getInteger(MediaFormat.KEY_WIDTH);
        int origHeight = videoFormat.getInteger(MediaFormat.KEY_HEIGHT);

        // Calculate new dimensions (reduce by ~20%)
        int newWidth = (origWidth / 16) * 16; // Align to 16
        int newHeight = (origHeight / 16) * 16;

        Log.d(TAG, "Original: " + origWidth + "x" + origHeight +
                " → New: " + newWidth + "x" + newHeight);

        // Create output format
        MediaFormat outputFormat = MediaFormat.createVideoFormat("video/avc", newWidth, newHeight);
        outputFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        outputFormat.setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BITRATE);
        outputFormat.setInteger(MediaFormat.KEY_FRAME_RATE, VIDEO_FRAME_RATE);
        outputFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, VIDEO_IFRAME_INTERVAL);

        // Create muxer
        MediaMuxer muxer = new MediaMuxer(outputFile.getAbsolutePath(),
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

        // Find encoder
        MediaCodec encoder = MediaCodec.createEncoderByType("video/avc");
        encoder.configure(outputFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        encoder.start();

        // Find decoder
        MediaCodec decoder = MediaCodec.createDecoderByType(
                videoFormat.getString(MediaFormat.KEY_MIME));
        decoder.configure(videoFormat, null, null, 0);
        decoder.start();

        extractor.selectTrack(videoTrackIndex);

        int muxerVideoTrackIndex = -1;
        boolean muxerStarted = false;
        long totalExtractedDuration = 0;
        int frameCount = 0;

        MediaCodec.BufferInfo decoderBufferInfo = new MediaCodec.BufferInfo();
        MediaCodec.BufferInfo encoderBufferInfo = new MediaCodec.BufferInfo();

        boolean decoderInputEOS = false;
        boolean decoderOutputEOS = false;
        boolean encoderInputEOS = false;
        boolean encoderOutputEOS = false;

        // Estimate total frames for progress tracking
        long estimatedTotalFrames = (long) (videoFormat.getLong(MediaFormat.KEY_DURATION) *
                VIDEO_FRAME_RATE / 1000000);

        try {
            while (!encoderOutputEOS && !isCancelled) {
                // Step 1: Extract compressed video frame
                if (!decoderInputEOS) {
                    int inputBufferIndex = decoder.dequeueInputBuffer(TIMEOUT_USEC);
                    if (inputBufferIndex >= 0) {
                        ByteBuffer inputBuffer = decoder.getInputBuffer(inputBufferIndex);
                        int sampleSize = extractor.readSampleData(inputBuffer, 0);

                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inputBufferIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            decoderInputEOS = true;
                        } else {
                            long presentationTimeUs = extractor.getSampleTime();
                            decoder.queueInputBuffer(inputBufferIndex, 0, sampleSize,
                                    presentationTimeUs, 0);
                            extractor.advance();
                        }
                    }
                }

                // Step 2: Decode frame
                int decoderOutputIndex = decoder.dequeueOutputBuffer(decoderBufferInfo,
                        TIMEOUT_USEC);

                if (decoderOutputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // Format changed, can be handled if needed
                } else if (decoderOutputIndex >= 0) {
                    long presentationTimeUs = decoderBufferInfo.presentationTimeUs;

                    boolean doRender = decoderBufferInfo.size > 0 && !decoderOutputEOS;
                    decoder.releaseOutputBuffer(decoderOutputIndex, doRender);

                    if ((decoderBufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        decoderOutputEOS = true;
                    }
                }

                // Step 3: Get encoded frame from encoder
                int encoderOutputIndex = encoder.dequeueOutputBuffer(encoderBufferInfo,
                        TIMEOUT_USEC);

                if (encoderOutputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        muxerVideoTrackIndex = muxer.addTrack(encoder.getOutputFormat());
                        muxer.start();
                        muxerStarted = true;
                    }
                } else if (encoderOutputIndex >= 0) {
                    ByteBuffer encodedData = encoder.getOutputBuffer(encoderOutputIndex);

                    if ((encoderBufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (muxerStarted) {
                            muxer.writeSampleData(muxerVideoTrackIndex, encodedData,
                                    encoderBufferInfo);
                            frameCount++;
                            totalExtractedDuration = encoderBufferInfo.presentationTimeUs;

                            // Update progress
                            if (callback != null && estimatedTotalFrames > 0) {
                                int progress = (int) ((frameCount * 100) / estimatedTotalFrames);
                                progress = Math.min(progress, 99); // Cap at 99%
                                callback.onProgress(progress);
                            }
                        }
                    }

                    encoder.releaseOutputBuffer(encoderOutputIndex, false);

                    if ((encoderBufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        encoderOutputEOS = true;
                    }
                }

                // Step 4: Signal encoder EOS if decoder is done
                if (decoderOutputEOS && !encoderInputEOS) {
                    int inputBufferIndex = encoder.dequeueInputBuffer(TIMEOUT_USEC);
                    if (inputBufferIndex >= 0) {
                        encoder.queueInputBuffer(inputBufferIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        encoderInputEOS = true;
                    }
                }
            }

            Log.d(TAG, "Transcoding completed. Frames processed: " + frameCount);

        } finally {
            // Cleanup
            if (muxerStarted) {
                muxer.stop();
            }
            muxer.release();
            encoder.stop();
            encoder.release();
            decoder.stop();
            decoder.release();
            extractor.release();
        }

        if (isCancelled) {
            outputFile.delete();
            throw new Exception("Transcoding cancelled");
        }

        if (callback != null) {
            callback.onSuccess(outputFile);
        }
    }

    /**
     * Cancel ongoing transcoding operation
     */
    public void cancel() {
        isCancelled = true;
    }
}