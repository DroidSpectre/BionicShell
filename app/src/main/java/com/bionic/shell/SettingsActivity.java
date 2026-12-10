package com.bionic.shell;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;
import com.bionic.shell.R;

import java.io.File;

public final class SettingsActivity extends Activity {

    private static final int[] CONTEXT_VALUES = new int[] {
            1024, 2048, 4096, 8192, 12288, 16384, 32768
    };
    private static final String[] CONTEXT_LABELS = new String[] {
            "1K", "2K", "4K", "8K", "12K", "16K", "32K"
    };
    private static final int COLOR_FITS = 0xff66bb6a;
    private static final int COLOR_TIGHT = 0xffffb300;
    private static final int COLOR_OVER = 0xffef5350;
    private static final int COLOR_NORMAL = 0xffd0d0d0;

    private RadioGroup mContextGroup;
    private TextView mContextInfo;
    private RadioGroup mThreads;
    private CheckBox mReasoning;
    private final int[] mContextIds = new int[CONTEXT_VALUES.length];
    private long mModelBytes;
    private String mModelName = "";
    private long mAvailableBytes;
    private long mTotalBytes;
    private long mSwapTotalBytes;
    private long mSwapFreeBytes;

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_settings);
        WindowInsetsHelper.apply(this, findViewById(android.R.id.content), true);

        mContextGroup = (RadioGroup) findViewById(R.id.rgContext);
        mContextInfo = (TextView) findViewById(R.id.tvContextInfo);
        mThreads = (RadioGroup) findViewById(R.id.rgThreads);
        mReasoning = (CheckBox) findViewById(R.id.cbReasoning);
        Ui.styleCheckBox(this, mReasoning);

        loadResources();
        buildContextOptions();
        checkContext(ServerSettings.getContext(this));
        applyContextColors();
        updateContextInfo();

        mContextGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                updateContextInfo();
            }
        });

        checkThreads(ServerSettings.getThreads(this));
        mReasoning.setChecked(ServerSettings.getReasoning(this));

        Button save = (Button) findViewById(R.id.btnSave);
        Ui.styleButton(this, save, true);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                save();
            }
        });

        Button cancel = (Button) findViewById(R.id.btnCancel);
        Ui.styleButton(this, cancel, false);
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                finish();
            }
        });
    }

    protected void onResume() {
        super.onResume();
        if (mContextGroup == null) {
            return;
        }
        loadResources();
        applyContextColors();
        updateContextInfo();
    }

    private void buildContextOptions() {
        for (int i = 0; i < CONTEXT_VALUES.length; i++) {
            RadioButton button = new RadioButton(this);
            button.setId(View.generateViewId());
            button.setTextSize(15.0f);
            button.setPadding(0, 2, 0, 2);
            mContextGroup.addView(button);
            mContextIds[i] = button.getId();
        }
    }

    private void loadResources() {
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        if (manager != null) {
            manager.getMemoryInfo(info);
        }
        mAvailableBytes = info.availMem;
        mTotalBytes = info.totalMem;

        String path = ServerSettings.getModelPath(this);
        File model = path.length() == 0 ? null : new File(path);
        if (model != null && model.isFile()) {
            mModelName = model.getName();
            mModelBytes = model.length();
        } else {
            mModelName = "";
            mModelBytes = 0;
        }

        MemInfo swap = MemInfo.read();
        mSwapTotalBytes = swap.swapTotalBytes;
        mSwapFreeBytes = swap.swapFreeBytes;
    }

    private void checkContext(long context) {
        int index = nearestContext(context);
        mContextGroup.check(mContextIds[index]);
    }

    private int nearestContext(long context) {
        int best = 0;
        long bestDiff = Long.MAX_VALUE;
        for (int i = 0; i < CONTEXT_VALUES.length; i++) {
            long diff = Math.abs((long) CONTEXT_VALUES[i] - context);
            if (diff < bestDiff) {
                best = i;
                bestDiff = diff;
            }
        }
        return best;
    }

    private int selectedContextIndex() {
        int checked = mContextGroup.getCheckedRadioButtonId();
        for (int i = 0; i < mContextIds.length; i++) {
            if (mContextIds[i] == checked) {
                return i;
            }
        }
        return 0;
    }

    private int selectedContext() {
        return CONTEXT_VALUES[selectedContextIndex()];
    }

    private String contextLabel(int context) {
        for (int i = 0; i < CONTEXT_VALUES.length; i++) {
            if (CONTEXT_VALUES[i] == context) {
                return CONTEXT_LABELS[i];
            }
        }
        return String.valueOf(context);
    }

    private void applyContextColors() {
        for (int i = 0; i < mContextIds.length; i++) {
            RadioButton button = (RadioButton) findViewById(mContextIds[i]);
            if (button == null) {
                continue;
            }
            long estimate = RamFit.estimateBytes(mModelBytes, CONTEXT_VALUES[i]);
            int color = colorFor(RamFit.classifyAvailable(estimate, mAvailableBytes));
            button.setTextColor(color);
            button.setButtonTintList(ColorStateList.valueOf(color));
            button.setText(CONTEXT_LABELS[i] + "  ·  ~"
                    + Formatter.formatFileSize(this, estimate));
        }
    }

    private void updateContextInfo() {
        int context = selectedContext();
        long estimate = RamFit.estimateBytes(mModelBytes, context);
        int fit = RamFit.classifyAvailable(estimate, mAvailableBytes);
        int suggestedContext = mModelBytes > 0
                ? RamFit.suggestContext(mModelBytes, mAvailableBytes, CONTEXT_VALUES) : 0;
        int suggestedThreads = RamFit.suggestThreads(mTotalBytes);

        StringBuilder text = new StringBuilder();
        text.append("Model: ");
        if (mModelBytes > 0) {
            text.append(mModelName).append(" (")
                    .append(Formatter.formatFileSize(this, mModelBytes)).append(')');
        } else {
            text.append("none selected");
        }
        text.append('\n');
        text.append("Selected: ").append(contextLabel(context)).append(" (")
                .append(context).append(" tokens) · estimated ")
                .append(Formatter.formatFileSize(this, estimate)).append(" · ")
                .append(fitText(fit)).append('\n');
        text.append("Available: ")
                .append(Formatter.formatFileSize(this, mAvailableBytes)).append(" free / ")
                .append(Formatter.formatFileSize(this, mTotalBytes)).append(" total");
        if (mSwapTotalBytes > 0) {
            long used = Math.max(0, mSwapTotalBytes - mSwapFreeBytes);
            text.append(" · swap ").append(Formatter.formatFileSize(this, used))
                    .append('/').append(Formatter.formatFileSize(this, mSwapTotalBytes));
        }
        text.append('\n');
        if (suggestedContext > 0) {
            text.append("Suggested: ").append(contextLabel(suggestedContext))
                    .append(" context, ").append(suggestedThreads).append(" threads");
        } else {
            text.append("Suggested: choose a model first");
        }
        text.append('\n');
        if (mModelBytes <= 0) {
            text.append("Choose a model on the Server screen for a model-aware estimate.");
        } else if (fit == RamFit.OVER) {
            text.append("Reduce context or free RAM; this setting will lean on swap.");
        } else if (fit == RamFit.TIGHT) {
            text.append("Workable now; close other apps before starting the server.");
        } else {
            text.append("Comfortable headroom for this model and context.");
        }
        mContextInfo.setText(text.toString());
        mContextInfo.setTextColor(mModelBytes > 0 ? colorFor(fit) : COLOR_NORMAL);
    }

    private static int colorFor(int fit) {
        if (fit == RamFit.OVER) {
            return COLOR_OVER;
        }
        if (fit == RamFit.TIGHT) {
            return COLOR_TIGHT;
        }
        return COLOR_FITS;
    }

    private static String fitText(int fit) {
        if (fit == RamFit.OVER) {
            return "red — over free RAM";
        }
        if (fit == RamFit.TIGHT) {
            return "yellow — tight";
        }
        return "green — comfortable";
    }

    private void checkThreads(int threads) {
        int id = R.id.rbThreads4;
        if (threads <= 2) {
            id = R.id.rbThreads2;
        } else if (threads >= 6) {
            id = R.id.rbThreads6;
        }
        mThreads.check(id);
    }

    private int selectedThreads() {
        int id = mThreads.getCheckedRadioButtonId();
        if (id == R.id.rbThreads2) {
            return 2;
        }
        if (id == R.id.rbThreads6) {
            return 6;
        }
        return 4;
    }

    private void save() {
        int context = selectedContext();
        int threads = selectedThreads();
        boolean reasoning = mReasoning.isChecked();

        ServerSettings.setContext(this, context);
        ServerSettings.setThreads(this, threads);
        ServerSettings.setReasoning(this, reasoning);

        AppLog.appendLine(AppLog.SYSTEM, "settings: context=" + context + " threads=" + threads
                + " reasoning=" + reasoning);

        Toast.makeText(this,
                LlamaRuntime.isRunning()
                        ? "Settings saved; restart the server to apply"
                        : "Settings saved",
                Toast.LENGTH_LONG).show();
        finish();
    }
}
