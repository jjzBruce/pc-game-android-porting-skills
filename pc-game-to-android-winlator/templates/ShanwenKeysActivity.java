// TEMPLATE ? reference implementation of the in-app key-mapping page (see references/05-touch-controls-mapping.md).
// Reuse: copy to app/src/main/java/com/winlator/, register in AndroidManifest (exported=false,
// AppThemeDark, sensorLandscape) and pass ShanwenSetup.TOUCH_PROFILE_ID / buildTouchProfile().
// Add a floating button in XServerDisplayActivity.setupUI() that starts this activity for result
// and hot-reloads the profile in onActivityResult.
package com.winlator;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.inputcontrols.ControlsProfile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;

/**
 * In-app key mapping page for the Shanwen touch profile.
 * Lets the user remap any button (D-Pad directions, ABXY, Start/Option, custom keys),
 * add new keys, delete them, restore defaults and open the visual layout editor.
 */
public class ShanwenKeysActivity extends AppCompatActivity {
    private static final int REQUEST_LAYOUT_EDITOR = 201;

    private static final String[] KEY_IDS;
    private static final String[] KEY_LABELS;

    private File profileFile;
    private JSONObject profile;
    private LinearLayout listContainer;

    static {
        ArrayList<String> ids = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        addKey(ids, labels, "MOUSE_LEFT_BUTTON", "鼠标左键");
        addKey(ids, labels, "MOUSE_RIGHT_BUTTON", "鼠标右键");
        addKey(ids, labels, "MOUSE_MIDDLE_BUTTON", "鼠标中键");
        addKey(ids, labels, "MOUSE_SCROLL_UP", "滚轮上");
        addKey(ids, labels, "MOUSE_SCROLL_DOWN", "滚轮下");
        addKey(ids, labels, "KEY_SPACE", "空格");
        addKey(ids, labels, "KEY_ENTER", "回车 Enter");
        addKey(ids, labels, "KEY_ESC", "Esc（菜单/返回）");
        addKey(ids, labels, "KEY_TAB", "Tab");
        addKey(ids, labels, "KEY_BKSP", "退格 Backspace");
        addKey(ids, labels, "KEY_SHIFT_L", "Shift（按住）");
        addKey(ids, labels, "KEY_CTRL_L", "Ctrl（按住）");
        addKey(ids, labels, "KEY_ALT_L", "Alt（按住）");
        addKey(ids, labels, "KEY_UP", "方向键 ↑");
        addKey(ids, labels, "KEY_DOWN", "方向键 ↓");
        addKey(ids, labels, "KEY_LEFT", "方向键 ←");
        addKey(ids, labels, "KEY_RIGHT", "方向键 →");
        addKey(ids, labels, "KEY_INSERT", "Insert");
        addKey(ids, labels, "KEY_DEL", "Delete");
        addKey(ids, labels, "KEY_HOME", "Home");
        addKey(ids, labels, "KEY_END", "End");
        addKey(ids, labels, "KEY_PG_UP", "PageUp");
        addKey(ids, labels, "KEY_PG_DOWN", "PageDown");
        for (int i = 1; i <= 12; i++) addKey(ids, labels, "KEY_F" + i, "F" + i);
        for (char c = 'A'; c <= 'Z'; c++) addKey(ids, labels, "KEY_" + c, c + "");
        for (char c = '0'; c <= '9'; c++) addKey(ids, labels, "KEY_" + c, c + "");
        addKey(ids, labels, "KEY_MINUS", "-");
        addKey(ids, labels, "KEY_COMMA", ",");
        addKey(ids, labels, "KEY_PERIOD", ".");
        addKey(ids, labels, "KEY_SEMICOLON", ";");
        addKey(ids, labels, "KEY_APOSTROPHE", "'");
        addKey(ids, labels, "KEY_SLASH", "/");
        addKey(ids, labels, "KEY_BACKSLASH", "\\");
        KEY_IDS = ids.toArray(new String[0]);
        KEY_LABELS = labels.toArray(new String[0]);
    }

    private static void addKey(ArrayList<String> ids, ArrayList<String> labels, String id, String label) {
        ids.add(id);
        labels.add(label);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppUtils.setActivityTheme(this);
        super.onCreate(savedInstanceState);
        profileFile = ControlsProfile.getProfileFile(this, ShanwenSetup.TOUCH_PROFILE_ID);
        loadProfile();
        setContentView(buildRootView());
        rebuildList();
    }

    private int dp(float value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    private void loadProfile() {
        try {
            if (profileFile.isFile()) {
                profile = new JSONObject(FileUtils.readString(profileFile));
                if (!profile.has("elements") || profile.getJSONArray("elements") == null) throw new Exception("bad profile");
                return;
            }
        } catch (Exception ignored) {}
        resetToDefault(false);
        if (profile == null) loadProfileFallback();
    }

    private void loadProfileFallback() {
        try {
            profile = new JSONObject();
            profile.put("id", ShanwenSetup.TOUCH_PROFILE_ID);
            profile.put("name", "山闻按键");
            profile.put("cursorSpeed", 1.0f);
            profile.put("elements", new JSONArray());
        } catch (Exception ignored) {}
    }

    private void resetToDefault(boolean rebuild) {
        try {
            profile = new JSONObject(ShanwenSetup.buildTouchProfile());
            saveProfile();
            if (rebuild) rebuildList();
        } catch (Exception e) {
            android.util.Log.e("ShanwenKeys", "reset default failed", e);
        }
    }

    private void saveProfile() {
        try {
            if (profile == null) return;
            FileUtils.writeString(profileFile, profile.toString());
            android.content.SharedPreferences prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this);
            prefs.edit()
                .putInt("shanwen_touch_profile_version", ShanwenSetup.TOUCH_PROFILE_VERSION)
                .putBoolean("move_cursor_to_touchpoint", true)
                .apply();
        } catch (Exception e) {
            android.util.Log.e("ShanwenKeys", "save profile failed", e);
        }
    }

    private TextView makeText(String text, float sizeSp, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(color);
        return tv;
    }

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        return b;
    }

    private View buildRootView() {
        int pad = dp(20);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(0xFF1B1E21);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        screen.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(makeText("山闻 · 按键映射", 24, 0xFFFFFFFF));
        TextView hint = makeText(
            "手指点击屏幕空白处 = 鼠标左键（指哪点哪）。\n" +
            "下面的每一行都可以「改键」；也可以「添加按键」增加任意新键。\n" +
            "点「调整布局」可以像手柄一样拖动按钮位置和大小。\n" +
            "改动会立即保存，点「完成」返回游戏后生效（编辑期间游戏自动暂停）。",
            14, 0xFFB0BEC5);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(6);
        hintLp.bottomMargin = dp(8);
        root.addView(hint, hintLp);

        // Touch behaviour: finger down = hold left mouse button (press on down, drag while held, release on up)
        final android.widget.CheckBox cbHold = new android.widget.CheckBox(this);
        cbHold.setText("按住屏幕 = 按住鼠标左键（按住拖动即拖拽；关闭则恢复为仅轻点单击）");
        cbHold.setTextColor(0xFFE0E0E0);
        cbHold.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cbHold.setChecked(androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean("touch_left_button_hold", true));
        cbHold.setOnCheckedChangeListener((btn, checked) -> {
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).edit()
                .putBoolean("touch_left_button_hold", checked).apply();
            AppUtils.showToast(this, checked ? "已开启：按住屏幕 = 按住左键（拖动即拖拽）" : "已关闭：仅轻点触发左键单击");
        });
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.bottomMargin = dp(8);
        root.addView(cbHold, cbLp);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        View divider = new View(this);
        divider.setBackgroundColor(0xFF3A4048);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        divLp.topMargin = dp(8);
        divLp.bottomMargin = dp(8);
        root.addView(divider, divLp);

        Button addButton = makeButton("＋ 添加按键");
        addButton.setOnClickListener(v -> showAddKeyDialog());
        root.addView(addButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button layoutButton = makeButton("调整布局（拖动位置 / 大小）");
        layoutButton.setOnClickListener(v -> {
            saveProfile();
            Intent intent = new Intent(this, ControlsEditorActivity.class);
            intent.putExtra("profile_id", ShanwenSetup.TOUCH_PROFILE_ID);
            startActivityForResult(intent, REQUEST_LAYOUT_EDITOR);
        });
        root.addView(layoutButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        Button resetButton = makeButton("恢复默认");
        resetButton.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle("恢复默认")
            .setMessage("将按键恢复为默认布局（方向键 / ABXY / Start / Option），你添加的按键会被清除。确定吗？")
            .setPositiveButton("恢复", (d, w) -> {
                resetToDefault(true);
                AppUtils.showToast(this, "已恢复默认布局");
            })
            .setNegativeButton("取消", null)
            .show());
        bottomRow.addView(resetButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button doneButton = makeButton("完成");
        doneButton.setOnClickListener(v -> {
            saveProfile();
            setResult(RESULT_OK);
            finish();
        });
        bottomRow.addView(doneButton, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Fixed footer: 恢复默认 / 完成 stay visible no matter how many keys were added
        bottomRow.setBackgroundColor(0xFF1B1E21);
        bottomRow.setPadding(pad, dp(6), pad, dp(10));
        screen.addView(bottomRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return screen;
    }

    private void rebuildList() {
        listContainer.removeAllViews();
        JSONArray elements = profile.optJSONArray("elements");
        if (elements == null) return;

        for (int i = 0; i < elements.length(); i++) {
            final int index = i;
            JSONObject el = elements.optJSONObject(i);
            if (el == null) continue;
            String type = el.optString("type", "BUTTON");

            if (type.equals("D_PAD") || type.equals("STICK")) {
                final String prefix = type.equals("STICK") ? "摇杆 · " : "方向键 · ";
                final String[] dirNames = {prefix + "上", prefix + "右", prefix + "下", prefix + "左"};
                for (int slot = 0; slot < 4; slot++) {
                    final int bSlot = slot;
                    String binding = getBinding(el, slot);
                    listContainer.addView(makeRow(dirNames[slot], labelOf(binding), false,
                        () -> showBindingPicker(newBinding -> {
                            try {
                                JSONArray bindings = el.optJSONArray("bindings");
                                if (bindings != null && bSlot < bindings.length()) bindings.put(bSlot, newBinding);
                                saveProfile();
                                rebuildList();
                                AppUtils.showToast(this, dirNames[bSlot] + " → " + labelOf(newBinding));
                            } catch (Exception e) {
                                android.util.Log.e("ShanwenKeys", "set dpad binding failed", e);
                            }
                        }),
                        null));
                }
            }
            else {
                String text = el.optString("text", "");
                String binding = getBinding(el, 0);
                String name = text.isEmpty() ? labelOf(binding) : text;
                listContainer.addView(makeRow(name, labelOf(binding), true,
                    () -> showBindingPicker(newBinding -> {
                        try {
                            JSONArray bindings = el.optJSONArray("bindings");
                            if (bindings == null) {
                                bindings = new JSONArray();
                                for (int k = 0; k < 4; k++) bindings.put("NONE");
                            }
                            bindings.put(0, newBinding);
                            el.put("bindings", bindings);
                            if (text.isEmpty()) el.put("text", shortLabel(newBinding));
                            saveProfile();
                            rebuildList();
                            AppUtils.showToast(this, name + " → " + labelOf(newBinding));
                        } catch (Exception e) {
                            android.util.Log.e("ShanwenKeys", "set binding failed", e);
                        }
                    }),
                    () -> {
                        try {
                            elements.remove(index);
                            saveProfile();
                            rebuildList();
                            AppUtils.showToast(this, "已删除「" + name + "」");
                        } catch (Exception e) {
                            android.util.Log.e("ShanwenKeys", "remove element failed", e);
                        }
                    }));
            }

            View line = new View(this);
            line.setBackgroundColor(0xFF2B3036);
            listContainer.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        }
    }

    private String getBinding(JSONObject element, int slot) {
        try {
            JSONArray bindings = element.optJSONArray("bindings");
            if (bindings != null && slot < bindings.length()) return bindings.optString(slot, "NONE");
        } catch (Exception ignored) {}
        return "NONE";
    }

    private View makeRow(String name, String bindingLabel, boolean deletable, Runnable onChange, Runnable onDelete) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView tvName = makeText(name, 17, 0xFFFFFFFF);
        tvName.setSingleLine(true);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT);
        row.addView(tvName, nameLp);

        TextView tvBinding = makeText(bindingLabel, 15, 0xFF80CBC4);
        tvBinding.setSingleLine(true);
        row.addView(tvBinding, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button edit = makeButton("改键");
        edit.setOnClickListener(v -> onChange.run());
        row.addView(edit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (deletable) {
            Button del = makeButton("删除");
            del.setOnClickListener(v -> onDelete.run());
            row.addView(del, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return row;
    }

    private interface BindingCallback {
        void onPicked(String bindingId);
    }

    private void showBindingPicker(final BindingCallback callback) {
        new AlertDialog.Builder(this)
            .setTitle("选择要映射的按键")
            .setItems(KEY_LABELS, (dialog, which) -> callback.onPicked(KEY_IDS[which]))
            .setNegativeButton("取消", null)
            .show();
    }

    private void showAddKeyDialog() {
        new AlertDialog.Builder(this)
            .setTitle("添加按键：选择要映射的键")
            .setItems(KEY_LABELS, (dialog, which) -> addCustomButton(KEY_IDS[which]))
            .setNegativeButton("取消", null)
            .show();
    }

    private void addCustomButton(String bindingId) {
        try {
            JSONArray elements = profile.optJSONArray("elements");
            if (elements == null) {
                elements = new JSONArray();
                profile.put("elements", elements);
            }
            int buttonCount = 0;
            for (int i = 0; i < elements.length(); i++) {
                JSONObject el = elements.optJSONObject(i);
                if (el != null && "BUTTON".equals(el.optString("type"))) buttonCount++;
            }
            int extra = Math.max(0, buttonCount - 6); // first 6 buttons are the defaults X/Y/A/B/Start/Option
            double x = 0.30 + 0.055 * (extra % 8);
            double y = 0.94 - 0.09 * (extra / 8);
            x = Math.min(x, 0.70);

            JSONObject o = new JSONObject();
            o.put("type", "BUTTON");
            o.put("shape", "CIRCLE");
            o.put("bindings", new JSONArray().put(bindingId).put("NONE").put("NONE").put("NONE"));
            o.put("scale", 0.9);
            o.put("x", x);
            o.put("y", y);
            o.put("toggleSwitch", false);
            o.put("text", shortLabel(bindingId));
            o.put("iconId", 0);
            elements.put(o);
            saveProfile();
            rebuildList();
            AppUtils.showToast(this, "已添加「" + labelOf(bindingId) + "」，可在「调整布局」里拖动位置");
        } catch (Exception e) {
            android.util.Log.e("ShanwenKeys", "add custom button failed", e);
        }
    }

    private static String labelOf(String bindingId) {
        for (int i = 0; i < KEY_IDS.length; i++) if (KEY_IDS[i].equals(bindingId)) return KEY_LABELS[i];
        return bindingId;
    }

    private static String shortLabel(String bindingId) {
        switch (bindingId) {
            case "MOUSE_LEFT_BUTTON": return "左键";
            case "MOUSE_RIGHT_BUTTON": return "右键";
            case "MOUSE_MIDDLE_BUTTON": return "中键";
            case "MOUSE_SCROLL_UP": return "滚上";
            case "MOUSE_SCROLL_DOWN": return "滚下";
            case "KEY_SPACE": return "空格";
            case "KEY_ENTER": return "回车";
            case "KEY_ESC": return "Esc";
            case "KEY_TAB": return "Tab";
            case "KEY_BKSP": return "退格";
            case "KEY_SHIFT_L": return "Shift";
            case "KEY_CTRL_L": return "Ctrl";
            case "KEY_ALT_L": return "Alt";
            case "KEY_UP": return "↑";
            case "KEY_DOWN": return "↓";
            case "KEY_LEFT": return "←";
            case "KEY_RIGHT": return "→";
            default:
                return bindingId.startsWith("KEY_") ? bindingId.substring(4) : bindingId;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_LAYOUT_EDITOR) {
            loadProfile();
            rebuildList();
        }
    }
}
