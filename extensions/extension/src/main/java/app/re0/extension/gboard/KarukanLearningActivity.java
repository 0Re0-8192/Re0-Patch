package app.re0.extension.gboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * What karukan has learned: a list to search, edit and delete, written to and read from a file.
 * Everything goes through the running engine, so a change holds for the very next conversion.
 */
@SuppressWarnings("unused")
public final class KarukanLearningActivity extends Activity {
    private static final String TAG = "KarukanLearning";
    private static final int REQUEST_EXPORT = 1;
    private static final int REQUEST_IMPORT = 2;
    private static final int MAX_CONTENT_DP = 600;
    private static final int MAX_IMPORT_BYTES = 8 << 20;

    private static final class Entry {
        final String reading;
        final String surface;

        Entry(String reading, String surface) {
            this.reading = reading;
            this.surface = surface;
        }
    }

    private Re0Ui.Palette palette;
    private final List<Entry> all = new ArrayList<>();
    private final List<Entry> shown = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private EditText search;
    private TextView empty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);
        palette = new Re0Ui.Palette(this);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = Re0Ui.dp(this, 16);
        content.setPadding(pad, 0, pad, 0);
        Re0Ui.title(this, content, palette, "学習データ");

        LinearLayout buttons = new LinearLayout(this);
        buttons.addView(button("書き出す", v -> startExport()));
        buttons.addView(button("読み込む", v -> startImport()));
        content.addView(buttons);

        search = new EditText(this);
        search.setHint("検索");
        search.setSingleLine(true);
        search.setTextColor(palette.text);
        search.setHintTextColor(palette.subText);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                filter();
            }
        });
        content.addView(search);

        empty = new TextView(this);
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        empty.setTextColor(palette.subText);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(0, Re0Ui.dp(this, 24), 0, 0);
        content.addView(empty);

        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> edit(shown.get(position)));
        content.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout holder = new FrameLayout(this);
        holder.setBackgroundColor(palette.background);
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, Re0Ui.dp(this, MAX_CONTENT_DP));
        holder.addView(content, new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL));
        Re0Ui.keepClearOfBars(holder);
        setContentView(holder);
        reload();
    }

    private View button(String text, View.OnClickListener onClick) {
        android.widget.Button button = Re0Ui.tonalButton(this, palette, text);
        button.setOnClickListener(onClick);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Re0Ui.dp(this, 48), 1);
        params.setMargins(Re0Ui.dp(this, 4), 0, Re0Ui.dp(this, 4), Re0Ui.dp(this, 8));
        button.setLayoutParams(params);
        return button;
    }

    /** Runs {@code work} off the main thread, then {@code then} on it; a failure is shown as a toast. */
    private <T> void run(Work<T> work, java.util.function.Consumer<T> then) {
        new Thread(() -> {
            try {
                T result = work.get();
                runOnUiThread(() -> then.accept(result));
            } catch (Exception ex) {
                Log.e(TAG, "failed", ex);
                runOnUiThread(() -> Toast.makeText(this, "失敗しました: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private interface Work<T> {
        T get() throws Exception;
    }

    private JSONObject call(String method, JSONObject params) throws IOException {
        JSONObject result = KarukanHook.learning(method, params);
        if (result == null) {
            throw new IOException("karukan の準備ができていません");
        }
        return result;
    }

    private void reload() {
        empty.setText("…");
        empty.setVisibility(View.VISIBLE);
        run(() -> {
            JSONObject result = KarukanHook.learning("learning_list", new JSONObject());
            if (result == null) {
                return null;
            }
            JSONArray rows = result.getJSONArray("entries");
            List<Entry> entries = new ArrayList<>(rows.length());
            for (int i = 0; i < rows.length(); i++) {
                JSONArray row = rows.getJSONArray(i);
                entries.add(new Entry(row.getString(0), row.getString(1)));
            }
            return entries;
        }, entries -> {
            all.clear();
            if (entries != null) {
                all.addAll(entries);
            }
            filter();
            if (entries == null) {
                empty.setText("karukan の準備ができていません");
                empty.setVisibility(View.VISIBLE);
            }
        });
    }

    private void filter() {
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        for (Entry entry : all) {
            if (entry.reading.contains(query) || entry.surface.toLowerCase(Locale.ROOT).contains(query)) {
                shown.add(entry);
            }
        }
        empty.setText("ありません");
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void edit(Entry entry) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(Re0Ui.dp(this, 24), Re0Ui.dp(this, 8), Re0Ui.dp(this, 24), 0);
        EditText reading = field(fields, "読み", entry.reading);
        EditText surface = field(fields, "表記", entry.surface);
        new AlertDialog.Builder(this)
                .setView(fields)
                .setPositiveButton("保存", (d, w) -> change("learning_edit", entry,
                        reading.getText().toString().trim(), surface.getText().toString().trim()))
                .setNeutralButton("削除", (d, w) -> change("learning_remove", entry, null, null))
                .setNegativeButton("キャンセル", null)
                .show();
    }

    private EditText field(LinearLayout parent, String label, String value) {
        TextView name = new TextView(this);
        name.setText(label);
        parent.addView(name);
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setText(value);
        parent.addView(field);
        return field;
    }

    private void change(String method, Entry entry, String newReading, String newSurface) {
        run(() -> {
            JSONObject params = new JSONObject().put("reading", entry.reading).put("surface", entry.surface);
            if (newReading != null) {
                params.put("new_reading", newReading).put("new_surface", newSurface);
            }
            return call(method, params);
        }, result -> reload());
    }

    private void startExport() {
        String name = "karukan-learning-" + new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date()) + ".tsv";
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/tab-separated-values")
                .putExtra(Intent.EXTRA_TITLE, name), REQUEST_EXPORT);
    }

    private void startImport() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*"), REQUEST_IMPORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQUEST_EXPORT) {
            run(() -> {
                byte[] text = call("learning_export", new JSONObject()).getString("text")
                        .getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(text);
                }
                return true;
            }, done -> Toast.makeText(this, "書き出しました", Toast.LENGTH_SHORT).show());
        } else if (requestCode == REQUEST_IMPORT) {
            run(() -> {
                JSONObject params = new JSONObject().put("text", read(uri));
                return call("learning_import", params).getInt("taken");
            }, taken -> {
                Toast.makeText(this, taken + " 件読み込みました", Toast.LENGTH_SHORT).show();
                reload();
            });
        }
    }

    private String read(Uri uri) throws IOException, JSONException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = in.read(buffer)) > 0) {
                bytes.write(buffer, 0, n);
                if (bytes.size() > MAX_IMPORT_BYTES) {
                    throw new IOException("ファイルが大きすぎます");
                }
            }
            return bytes.toString("UTF-8");
        }
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View recycled, ViewGroup parent) {
            LinearLayout row = (LinearLayout) recycled;
            if (row == null) {
                row = new LinearLayout(KarukanLearningActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                int pad = Re0Ui.dp(KarukanLearningActivity.this, 10);
                row.setPadding(pad, pad, pad, pad);
                TextView surface = new TextView(KarukanLearningActivity.this);
                surface.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                surface.setTextColor(palette.text);
                row.addView(surface);
                TextView reading = new TextView(KarukanLearningActivity.this);
                reading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                reading.setTextColor(palette.subText);
                row.addView(reading);
            }
            Entry entry = shown.get(position);
            ((TextView) row.getChildAt(0)).setText(entry.surface);
            ((TextView) row.getChildAt(1)).setText(entry.reading);
            return row;
        }
    }
}
