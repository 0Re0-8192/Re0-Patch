package app.re0.extension.gboard;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The parts the screens of the patches are made of, in the style of the Gboard settings.
 */
final class Re0Ui {
    private Re0Ui() {
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** The top bar (a back arrow) and the title of a screen. */
    static void title(Activity activity, LinearLayout content, Palette palette, String text) {
        TextView back = new TextView(activity);
        back.setText("←");
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        back.setTextColor(palette.text);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> activity.finish());
        content.addView(back, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));

        TextView title = new TextView(activity);
        title.setText(text);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        title.setTextColor(palette.text);
        title.setPadding(dp(activity, 8), dp(activity, 8), dp(activity, 8), dp(activity, 20));
        content.addView(title);
    }

    /** Keeps a screen drawn under the system bars out from under them, and the icons of the bars visible. */
    static void keepClearOfBars(View view) {
        if (Build.VERSION.SDK_INT < 30) {
            return; // not drawn under the bars there
        }
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            android.view.WindowInsetsController controller = v.getWindowInsetsController();
            // From Android 15 the screen is under the bars, so their icons go by its color.
            if (Build.VERSION.SDK_INT >= 35 && controller != null) {
                int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(night(v.getContext()) ? 0 : light, light);
            }
            android.graphics.Insets bars = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout()
                            | android.view.WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return android.view.WindowInsets.CONSUMED;
        });
    }

    private static boolean night(Context context) {
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    static LinearLayout card(Context context, Palette palette) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 20), dp(context, 8), dp(context, 20), dp(context, 8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(palette.card);
        background.setCornerRadius(dp(context, 28));
        card.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(context, 12);
        card.setLayoutParams(params);
        return card;
    }

    /** One line of a card: a label that does something when tapped. */
    static TextView row(Context context, Palette palette, String label, Runnable onClick) {
        TextView row = new TextView(context);
        row.setText(label);
        row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        row.setTextColor(palette.text);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinHeight(dp(context, 56));
        TypedValue ripple = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            row.setBackgroundResource(ripple.resourceId);
        }
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    static Button tonalButton(Context context, Palette palette, String text) {
        Button button = new Button(context);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        button.setTextColor(palette.onAccentContainer);
        GradientDrawable background = new GradientDrawable();
        background.setColor(palette.accentContainer);
        background.setCornerRadius(dp(context, 100));
        button.setBackground(background);
        button.setStateListAnimator(null);
        return button;
    }

    /**
     * The colors of a screen. They follow the colors of the system (Material You) and the dark mode, so the screen
     * looks like the settings of Gboard.
     */
    static final class Palette {
        final int background;
        final int card;
        final int text;
        final int subText;
        final int accent;
        final int accentContainer;
        final int onAccentContainer;
        final int danger;

        Palette(Context context) {
            boolean night = night(context);
            boolean dynamic = Build.VERSION.SDK_INT >= 31;

            background = night ? color(context, dynamic, android.R.color.system_neutral1_900, 0xFF131314)
                    : color(context, dynamic, android.R.color.system_neutral1_10, 0xFFF4F5F7);
            card = night ? color(context, dynamic, android.R.color.system_neutral2_800, 0xFF212224)
                    : color(context, dynamic, android.R.color.system_neutral1_0, 0xFFFFFFFF);
            text = night ? color(context, dynamic, android.R.color.system_neutral1_100, 0xFFE6E6E9)
                    : color(context, dynamic, android.R.color.system_neutral1_900, 0xFF1B1B1F);
            subText = night ? color(context, dynamic, android.R.color.system_neutral2_300, 0xFFC4C6D0)
                    : color(context, dynamic, android.R.color.system_neutral2_600, 0xFF5E6064);
            accent = night ? color(context, dynamic, android.R.color.system_accent1_200, 0xFFA8C7FA)
                    : color(context, dynamic, android.R.color.system_accent1_600, 0xFF0B57D0);
            accentContainer = night ? color(context, dynamic, android.R.color.system_accent1_700, 0xFF0842A0)
                    : color(context, dynamic, android.R.color.system_accent1_100, 0xFFD3E3FD);
            onAccentContainer = night ? color(context, dynamic, android.R.color.system_accent1_100, 0xFFD3E3FD)
                    : color(context, dynamic, android.R.color.system_accent1_900, 0xFF041E49);
            danger = night ? 0xFFF2B8B5 : 0xFFB3261E;
        }

        private static int color(Context context, boolean dynamic, int resource, int fallback) {
            try {
                return dynamic ? context.getColor(resource) : fallback;
            } catch (Exception ex) {
                return fallback;
            }
        }
    }
}
