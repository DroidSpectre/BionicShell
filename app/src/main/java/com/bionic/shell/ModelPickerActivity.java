package com.bionic.shell;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;

public final class ModelPickerActivity extends Activity {
    public static final String EXTRA_MODEL_PATH = "model_path";

    private LinearLayout mContent;
    private long mTotalMemory;
    private long mAvailableMemory;
    private ModelDownloader mDownloader;

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        if (manager != null) {
            manager.getMemoryInfo(info);
        }
        mTotalMemory = info.totalMem;
        mAvailableMemory = info.availMem > 0 ? info.availMem : info.totalMem;

        ScrollView root = new ScrollView(this);
        root.setBackgroundColor(Ui.BG);
        mContent = new LinearLayout(this);
        mContent.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        mContent.setPadding(pad, pad, pad, pad);
        root.addView(mContent);

        mContent.addView(Ui.title(this, "Download a model"));

        TextView device = Ui.body(this, "Device RAM: "
                + Formatter.formatFileSize(this, mTotalMemory)
                + " (" + Formatter.formatFileSize(this, mAvailableMemory) + " free)."
                + " Models are saved in the app's internal storage for speed;"
                + " downloads are verified with SHA-256.");
        device.setPadding(0, dp(10), 0, 0);
        mContent.addView(device);

        section("RECOMMENDED");
        renderList(ModelCatalog.recommended());

        section("EXPERIMENTAL");
        TextView note = Ui.note(this, "Smaller or specialized models, including one "
                + "uncensored variant. Behavior and quality vary; use with caution.");
        note.setPadding(0, 0, 0, dp(8));
        mContent.addView(note);
        renderList(ModelCatalog.experimental());

        setContentView(root);
        WindowInsetsHelper.apply(this, root, false);
    }

    protected void onDestroy() {
        if (mDownloader != null) {
            mDownloader.cancel();
        }
        super.onDestroy();
    }

    private void section(String label) {
        mContent.addView(Ui.section(this, label));
    }

    private void renderList(List<ModelCatalog.CatalogModel> models) {
        for (int i = 0; i < models.size(); i++) {
            final ModelCatalog.CatalogModel model = models.get(i);
            Button row = Ui.button(this, model.getDisplayName());
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = dp(4);
            row.setLayoutParams(params);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    showModelDialog(model);
                }
            });
            mContent.addView(row);

            TextView meta = Ui.note(this, metaLine(model));
            meta.setPadding(dp(4), 0, dp(4), dp(12));
            mContent.addView(meta);
        }
    }

    private String metaLine(ModelCatalog.CatalogModel model) {
        long estimate = RamFit.estimateBytes(model.getSizeBytes(), model.getRecommendedContext());
        int fit = RamFit.classifyForDevice(estimate, mAvailableMemory, mTotalMemory);
        StringBuilder builder = new StringBuilder();
        builder.append(Formatter.formatFileSize(this, model.getSizeBytes()));
        builder.append("   ~RAM ").append(Formatter.formatFileSize(this, estimate));
        builder.append(" (").append(RamFit.label(fit)).append(")");
        builder.append("   ").append(model.getTag());
        builder.append("   ").append(model.getLicenseName());
        if (localFile(model).isFile()) {
            builder.append("   [downloaded]");
        }
        return builder.toString();
    }

    private File localFile(ModelCatalog.CatalogModel model) {
        return new File(RuntimePaths.models(this), model.getFileName());
    }

    private void showModelDialog(final ModelCatalog.CatalogModel model) {
        File existing = localFile(model);
        boolean downloaded = existing.isFile();
        boolean sizeOk = downloaded && existing.length() == model.getSizeBytes();

        StringBuilder message = new StringBuilder();
        if (model.isUncensored()) {
            message.append("Warning: this model had its safety alignment removed (uncensored)."
                    + " Outputs are not filtered.\n\n");
        }
        message.append(model.getDescription()).append("\n\n");
        message.append(model.getNotes()).append("\n\n");
        message.append("Size: ").append(Formatter.formatFileSize(this, model.getSizeBytes()));
        message.append("\nLicense: ").append(model.getLicenseName());
        message.append("\nTag: ").append(model.getTag());
        message.append("\nSource:\n").append(model.getSourceUrl());
        if (sizeOk) {
            message.append("\n\nAlready downloaded and ready to use.");
        } else if (downloaded) {
            message.append("\n\nA local file exists but its size does not match;"
                    + " download again to replace it.");
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(model.getDisplayName())
                .setMessage(message.toString())
                .setNeutralButton("Copy URL", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        copyText(model.getDownloadUrl());
                    }
                })
                .setNegativeButton("Close", null);
        if (sizeOk) {
            builder.setPositiveButton("Use existing", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    useExisting(model);
                }
            });
        } else {
            builder.setPositiveButton("Download", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    startDownload(model);
                }
            });
        }
        builder.show();
    }

    private void useExisting(ModelCatalog.CatalogModel model) {
        deliver(localFile(model));
    }

    private void startDownload(final ModelCatalog.CatalogModel model) {
        final File directory = RuntimePaths.models(this);
        final ModelDownloader downloader = new ModelDownloader(model);
        mDownloader = downloader;

        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        final TextView status = new TextView(this);
        status.setTextColor(0xffc0c0c0);
        status.setTextSize(13.0f);
        status.setText("Starting...");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);
        box.addView(bar);
        box.addView(status);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Downloading " + model.getDisplayName())
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setCancelable(false)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(
                new View.OnClickListener() {
                    public void onClick(View view) {
                        status.setText("Cancelling...");
                        downloader.cancel();
                    }
                });

        AppLog.appendLine(AppLog.SYSTEM, "download start: " + model.getFileName());
        new Thread(new Runnable() {
            public void run() {
                try {
                    File result = downloader.download(directory,
                            new ModelDownloader.ProgressListener() {
                                public void onProgress(final long bytesRead, final long totalBytes) {
                                    runOnUiThread(new Runnable() {
                                        public void run() {
                                            int percent = totalBytes > 0
                                                    ? (int) (bytesRead * 100 / totalBytes) : 0;
                                            if (percent > 100) {
                                                percent = 100;
                                            }
                                            bar.setProgress(percent);
                                            status.setText(Formatter.formatFileSize(
                                                    ModelPickerActivity.this, bytesRead)
                                                    + " / "
                                                    + Formatter.formatFileSize(
                                                    ModelPickerActivity.this, totalBytes)
                                                    + " (" + percent + "%)");
                                        }
                                    });
                                }
                            });
                    AppLog.appendLine(AppLog.SYSTEM,
                            "download done: " + result.getAbsolutePath());
                    final File done = result;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            mDownloader = null;
                            dialog.dismiss();
                            deliver(done);
                        }
                    });
                } catch (final Exception exception) {
                    AppLog.appendLine(AppLog.SYSTEM,
                            "download failed: " + exception.getMessage());
                    runOnUiThread(new Runnable() {
                        public void run() {
                            mDownloader = null;
                            dialog.dismiss();
                            Toast.makeText(ModelPickerActivity.this,
                                    downloader.isCancelled()
                                            ? "Download cancelled"
                                            : "Download failed: " + exception.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "bionicshell-model-download").start();
    }

    private void copyText(String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("model URL", text));
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show();
    }

    private void deliver(File file) {
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_MODEL_PATH, file.getAbsolutePath()));
        finish();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
