package app.re0.extension.gboard;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

/**
 * The one screen that has the settings of all the patches, opened from "Re0 Patch" in the Gboard settings.
 * <p>
 * Each patch with something to set adds a {@code meta-data} to this activity in the manifest, so only the
 * sections of the patches that were applied are shown.
 */
@SuppressWarnings("unused")
public final class Re0SettingsActivity extends Activity {
    private static final String TAG = "Re0Settings";
    private static final int MAX_CONTENT_DP = 600;

    private Re0Ui.Palette palette;
    private LinearLayout content;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);
        palette = new Re0Ui.Palette(this);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = Re0Ui.dp(this, 16);
        content.setPadding(pad, 0, pad, Re0Ui.dp(this, 32));
        Re0Ui.title(this, content, palette, "Re0 Patch");

        Bundle features = features();
        if (features.getBoolean("re0.background")) {
            LinearLayout card = section("背景");
            card.addView(Re0Ui.row(this, palette, "動画・画像を選ぶ", () -> open(BackgroundPickerActivity.class)));
        }
        if (features.getBoolean("re0.half_width_digits")) {
            LinearLayout card = section("入力");
            addSwitch(card, "数字を常に半角で入力",
                    SettingsReader.getBoolean(this, JapaneseDigitsPatch.PREFERENCE_KEY, true),
                    on -> SettingsReader.preferences(this).edit()
                            .putBoolean(JapaneseDigitsPatch.PREFERENCE_KEY, on).apply());
        }
        if (features.getBoolean("re0.karukan")) {
            LinearLayout card = section("karukan");
            addFlagSwitch(card, "karukan で変換", "off.flag", false);
            addFlagSwitch(card, "Mozc の候補も出す", "nohybrid.flag", false);
            addModelFlagSwitch(card, "軽量モデルのみ使う (Q4_K_M)", "light_model_only.flag", true);
            addModelFlagSwitch(card, "高精度リランク (t310-1500)", "norerank.flag", false);
            addFlagSwitch(card, "モバイル通信でも取得", "download_metered.flag", true);
            card.addView(Re0Ui.row(this, palette, "学習データ", () -> open(KarukanLearningActivity.class)));
        }
        if (features.getBoolean("re0.backup")) {
            LinearLayout card = section("設定の保存");
            card.addView(Re0Ui.row(this, palette, "書き出し・読み込み", () -> open(BackupActivity.class)));
        }

        // The content is not wider than a phone, and in the middle on a large screen.
        FrameLayout holder = new FrameLayout(this);
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, Re0Ui.dp(this, MAX_CONTENT_DP));
        holder.addView(content, new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(palette.background);
        scroll.setFillViewport(true);
        scroll.addView(holder);
        Re0Ui.keepClearOfBars(scroll);
        setContentView(scroll);
    }

    private Bundle features() {
        try {
            ActivityInfo info = getPackageManager().getActivityInfo(getComponentName(), PackageManager.GET_META_DATA);
            if (info.metaData != null) {
                return info.metaData;
            }
        } catch (PackageManager.NameNotFoundException ex) {
            Log.e(TAG, "no activity info", ex);
        }
        return new Bundle();
    }

    private LinearLayout section(String name) {
        TextView label = new TextView(this);
        label.setText(name);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTextColor(palette.accent);
        label.setPadding(Re0Ui.dp(this, 20), Re0Ui.dp(this, 8), 0, Re0Ui.dp(this, 8));
        content.addView(label);
        LinearLayout card = Re0Ui.card(this, palette);
        content.addView(card);
        return card;
    }

    private void addSwitch(LinearLayout card, String label, boolean on, Consumer<Boolean> changed) {
        Switch view = new Switch(this);
        view.setText(label);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        view.setTextColor(palette.text);
        view.setMinHeight(Re0Ui.dp(this, 56));
        view.setChecked(on);
        view.setOnCheckedChangeListener((button, checked) -> changed.accept(checked));
        card.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** A switch kept as a file in the karukan folder; {@code onIsFile}: the file means on. */
    private void addFlagSwitch(LinearLayout card, String label, String file, boolean onIsFile) {
        addSwitch(card, label, KarukanHook.hasFlag(this, file) == onIsFile,
                on -> KarukanHook.setFlag(this, file, on == onIsFile));
    }

    /** A model switch: updates the flag, triggers background fetch if needed, and notifies restart. */
    private void addModelFlagSwitch(LinearLayout card, String label, String file, boolean onIsFile) {
        addSwitch(card, label, KarukanHook.hasFlag(this, file) == onIsFile, on -> {
            KarukanHook.setFlag(this, file, on == onIsFile);
            KarukanHook.onModelSettingChanged(this);
            Toast.makeText(this, "Gboard の再起動後に反映されます", Toast.LENGTH_SHORT).show();
        });
    }

    private void open(Class<? extends Activity> screen) {
        startActivity(new Intent(this, screen));
    }
}
