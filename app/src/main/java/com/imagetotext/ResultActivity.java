package com.imagetotext;

import androidx.appcompat.app.AppCompatActivity;

import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Bundle;
import android.util.Base64;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Objects;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class ResultActivity extends AppCompatActivity {

    private ImageView imageView;
    private TextView textResult;
    private ProgressDialog progressDialog;
    private static final String GEMINI_API_KEY = "AIzaSyBdclFHnb_OzGYZIEvOcgduX1tClPTW2dE"; // 🔑 put your real key here
    private Bitmap bitmap;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_result);

        imageView = findViewById(R.id.imageViewResult);
        textResult = findViewById(R.id.textResult);
        progressDialog = new ProgressDialog(this);
        progressDialog.setMessage("Analyzing image, please wait...");
        progressDialog.setCancelable(false);

        Button btnShare = findViewById(R.id.btnShare);
        btnShare.setOnClickListener(v -> {
            String description = textResult.getText().toString();
            if (description.trim().isEmpty()) {
                Toast.makeText(ResultActivity.this, "No description to share", Toast.LENGTH_SHORT).show();
            } else {
                Intent shareIntent = new Intent(Intent.ACTION_SEND);
                shareIntent.setType("text/plain");
                shareIntent.putExtra(Intent.EXTRA_TEXT, description);
                startActivity(Intent.createChooser(shareIntent, "Share via"));
            }
        });

        // Load image from MainActivity
        String imageUriString = getIntent().getStringExtra("image_uri");
        if (imageUriString != null) {
            try {
                Uri imageUri = Uri.parse(imageUriString);
                bitmap = BitmapFactory.decodeStream(getContentResolver().openInputStream(imageUri));
                imageView.setImageBitmap(bitmap);
                progressDialog.show();
                extractTextThenDescribe(bitmap);
            } catch (Exception e) {
                textResult.setText("Error loading image: " + e.getMessage());
            }
        } else {
            textResult.setText("Error: No image found!");
        }
    }

    /**
     * Step 1 — Extract any text from image using ML Kit OCR
     */
    private void extractTextThenDescribe(Bitmap bitmap) {
        InputImage image = InputImage.fromBitmap(bitmap, 0);
        com.google.mlkit.vision.text.TextRecognizer recognizer =
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);

        recognizer.process(image)
                .addOnSuccessListener(result -> {
                    String extractedText = result.getText();
                    new DescribeImageTask(bitmap, extractedText).execute();
                })
                .addOnFailureListener(e -> {
                    progressDialog.dismiss();
                    textResult.setText("Text extraction failed: " + e.getMessage());
                });
    }

    /**
     * Step 2 — Send image + extracted text to Gemini Vision API
     */
    private class DescribeImageTask extends AsyncTask<Void, Void, String> {
        private final Bitmap bitmap;
        private final String extractedText;

        DescribeImageTask(Bitmap bmp, String extractedText) {
            this.bitmap = bmp;
            this.extractedText = extractedText == null ? "" : extractedText;
        }

        @Override
        protected String doInBackground(Void... voids) {
            try {
                OkHttpClient client = new OkHttpClient.Builder()
                        .connectTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                        .writeTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                        .retryOnConnectionFailure(true)
                        .build();


                // Convert image to Base64
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, baos);
                String base64Image = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

                // Build correct Gemini request body
                JsonArray contents = new JsonArray();
                JsonObject content = new JsonObject();

                JsonArray parts = new JsonArray();

                // Add descriptive text instruction
                JsonObject textPart = new JsonObject();
                textPart.addProperty("text",
                        "Provide a detailed human-like description of this image. " +
                                "Include what is happening, people, objects, colors, mood, and background. " +
                                "If there is any text visible in the image, include it as well. " +
                                "If there is any embedded artwork, painting, or photo, describe it too.\n\n" +
                                "Detected text (if any): " + extractedText);
                parts.add(textPart);

                // Add inline image
                JsonObject imagePart = new JsonObject();
                JsonObject inlineData = new JsonObject();
                inlineData.addProperty("mime_type", "image/jpeg");
                inlineData.addProperty("data", base64Image);
                imagePart.add("inline_data", inlineData);
                parts.add(imagePart);

                content.add("parts", parts);
                contents.add(content);

                JsonObject reqBody = new JsonObject();
                reqBody.add("contents", contents);

                RequestBody body = RequestBody.create(reqBody.toString(), MediaType.get("application/json"));

                // 🔧 ONLY CHANGE: use the correct v1 endpoint (no v1beta) and a valid model name.
                // You can use either flash or pro. Both work with images.
                Request request = new Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1/models/gemini-2.5-flash:generateContent")
                        // Alternative (slower but more detailed):
                        // .url("https://generativelanguage.googleapis.com/v1/models/gemini-1.5-pro:generateContent")
                        .addHeader("Content-Type", "application/json")
                        .addHeader("x-goog-api-key", GEMINI_API_KEY)
                        .post(body)
                        .build();

                Response response = client.newCall(request).execute();

                if (!response.isSuccessful()) {
                    String err = response.body() != null ? response.body().string() : "";
                    return "Error: " + response.code() + " " + response.message() + (err.isEmpty() ? "" : ("\n" + err));
                }

                String json = Objects.requireNonNull(response.body()).string();
                JsonObject jsonObj = JsonParser.parseString(json).getAsJsonObject();
                return jsonObj
                        .getAsJsonArray("candidates")
                        .get(0).getAsJsonObject()
                        .getAsJsonObject("content")
                        .getAsJsonArray("parts")
                        .get(0).getAsJsonObject()
                        .get("text").getAsString();

            } catch (IOException e) {
                return "Network error: " + e.getMessage();
            } catch (Exception ex) {
                return "Error: " + ex.getMessage();
            }
        }

        @Override
        protected void onPostExecute(String result) {
            progressDialog.dismiss();
            textResult.setText(result);
        }
    }
}
