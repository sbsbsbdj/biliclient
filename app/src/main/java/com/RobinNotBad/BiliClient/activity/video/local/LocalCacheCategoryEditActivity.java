package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.EditText;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.helper.sql.CacheCategoryStore;
import com.RobinNotBad.BiliClient.model.CacheCategory;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.google.android.material.card.MaterialCardView;

public class LocalCacheCategoryEditActivity extends BaseActivity {
    private static final long DELETE_CONFIRM_TIMEOUT = 3000L;

    private long categoryId;
    private EditText editTitle;
    private MaterialCardView btnSave;
    private MaterialCardView btnDelete;
    private int deleteClickCount = 0;
    private final Handler deleteResetHandler = new Handler(Looper.getMainLooper());
    private final Runnable resetDeleteClick = () -> deleteClickCount = 0;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_local_cache_category_edit);

        categoryId = getIntent().getLongExtra("categoryId", -1);
        editTitle = findViewById(R.id.editTitle);
        btnSave = findViewById(R.id.btnSave);
        btnDelete = findViewById(R.id.btnDelete);

        CacheCategory category = categoryId > 0
                ? CacheCategoryStore.getCategory(categoryId) : null;
        if (category == null) {
            MsgUtil.showMsg("分类不存在");
            finish();
            return;
        }

        editTitle.setText(category.name);
        editTitle.setSelection(editTitle.length());
        btnSave.setOnClickListener(v -> saveCategory());
        btnDelete.setOnClickListener(v -> handleDeleteClick());
    }

    private void saveCategory() {
        String title = editTitle.getText().toString().trim();
        if (title.isEmpty()) {
            MsgUtil.showMsg("请输入分类名称");
            return;
        }

        btnSave.setClickable(false);
        CenterThreadPool.run(() -> {
            try {
                CacheCategoryStore.renameCategory(categoryId, title);
                runOnUiThread(() -> {
                    btnSave.setClickable(true);
                    MsgUtil.showMsg("保存成功");
                    setResult(RESULT_OK);
                    finish();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    btnSave.setClickable(true);
                    MsgUtil.showMsg(readableNameError(e));
                });
            }
        });
    }

    private void handleDeleteClick() {
        deleteClickCount++;
        if (deleteClickCount == 1) {
            MsgUtil.showMsg("再次点击删除按钮确认删除");
            deleteResetHandler.removeCallbacks(resetDeleteClick);
            deleteResetHandler.postDelayed(resetDeleteClick,
                    DELETE_CONFIRM_TIMEOUT);
        } else {
            deleteClickCount = 0;
            deleteResetHandler.removeCallbacks(resetDeleteClick);
            deleteCategory();
        }
    }

    private void deleteCategory() {
        btnDelete.setClickable(false);
        CenterThreadPool.run(() -> {
            try {
                CacheCategoryStore.deleteCategory(categoryId);
                runOnUiThread(() -> {
                    btnDelete.setClickable(true);
                    MsgUtil.showMsg("分类已删除，视频已回到未分类");
                    setResult(RESULT_OK);
                    finish();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    btnDelete.setClickable(true);
                    report(e);
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        deleteResetHandler.removeCallbacks(resetDeleteClick);
        super.onDestroy();
    }

    private static String readableNameError(Exception error) {
        String message = error.getMessage();
        if (message != null && message.contains("UNIQUE"))
            return "已有同名分类";
        return message == null || message.isEmpty() ? "操作失败" : message;
    }
}
