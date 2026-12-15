package com.yihuashi.pic;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.*;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputFilter;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

public final class MainActivity extends Activity {
    private static final int PAPER = 0xfffffbf1;
    private static final int INK = 0xff27231e;
    private static final int MUTED = 0xff635b50;
    private static final int HAIRLINE = 0xffe7decf;
    private static final int GOLD = 0xffffd664;
    private static final int DECK = 0xffeee9df;
    private static final int BRUSH_MIN = 8, BRUSH_MAX = 70, BRUSH_GUIDE = 0xaaffc449;
    private static final int EDIT = 0, TONE = 1, RETOUCH = 2, FRAME = 3, CAPTION = 4;
    private static final int CROP = 0, ROTATE = 1, CORRECT = 2;
    private static final int ALLOW_INSTALL_SOURCE = 2;
    private static final String[] TABS = {"编辑", "调色", "消除笔", "边框", "署名"};
    private static final String[] EDIT_TOOLS = {"裁剪", "旋转", "矫正"};
    private static final String[] TONES = {"曝光", "亮度", "对比度", "饱和度", "色温"};
    private static final String ALBUM = "Pictures/一画室修图";
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yy-M-d", Locale.ROOT);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private final Handler updateHandler = new Handler(Looper.getMainLooper());
    private final Runnable updateTick = this::refreshDownload;
    private final ArrayDeque<PhotoEdit> undoStack = new ArrayDeque<>();
    private final ArrayDeque<PhotoEdit> redoStack = new ArrayDeque<>();
    private final Typeface[] typefaces = new Typeface[PhotoEdit.FONT_NAMES.length];
    private PhotoEdit edit = new PhotoEdit();
    private PhotoEdit beforeTool, beforeAuto, autoUndo, autoRedo;
    private Bitmap photo, gallery;
    private String savedFilename;
    private LinearLayout page, toolbar, panel, tabs, shortcuts;
    private CanvasView preview;
    private GalleryHome home;
    private ReleaseUpdate availableUpdate;
    private AlertDialog versionDialog;
    private ProgressBar updateProgress;
    private PackageInfo installedPackage;
    private UpdateDownload updateDownload;
    private UpdateDownload.State downloadState;
    private Uri verifiedUpdate;
    private String version;
    private boolean checkingUpdate, verifyingUpdate, resumed, requestingInstallAccess;
    private TextView title, undo, redo, save, pick, undoAuto, autoApply;
    private int tab, tone, editTool, savedCount;
    private int beforeAutoTab, beforeAutoTool, autoUndoTab, autoUndoTool;
    private boolean beforeAutoGuidePreview, autoUndoGuidePreview, beforeAutoDirty;
    private int brushSize = 24;
    private boolean busy, dirty, correctionPreview;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        typefaces[0] = Typeface.DEFAULT;
        try {
            installedPackage = getPackageManager().getPackageInfo(getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            version = installedPackage.versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException impossible) {
            throw new IllegalStateException(impossible);
        }
        StudioDiagnostics.step("launch version=" + version + " api=" + android.os.Build.VERSION.SDK_INT);
        Context app = getApplicationContext();
        updateWorker.execute(() -> StudioDiagnostics.recordSystemExits(app));
        updateDownload = UpdateDownload.restore(this);
        if (updateDownload != null && !ReleaseUpdate.newer(updateDownload.tag, version)) {
            updateDownload.remove();
            updateDownload = null;
        }
        requestingInstallAccess = state != null && state.getBoolean("requestingInstallAccess");
        showHome();
        openIntent(getIntent());
        checkForUpdate();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openIntent(intent);
    }

    @Override protected void onDestroy() {
        updateHandler.removeCallbacks(updateTick);
        worker.shutdown();
        updateWorker.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        refreshDownload();
    }

    @Override protected void onPause() {
        resumed = false;
        updateHandler.removeCallbacks(updateTick);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("requestingInstallAccess", requestingInstallAccess);
        super.onSaveInstanceState(state);
    }

    private void openIntent(Intent intent) {
        if (Intent.ACTION_EDIT.equals(intent.getAction())) {
            readPhoto(intent.getData());
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            readPhoto(intent.getParcelableExtra(Intent.EXTRA_STREAM));
        }
    }

    private void pickPhoto() {
        Runnable picker = () -> {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                Intent photos = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
                try {
                    startActivityForResult(photos, 1);
                    return;
                } catch (ActivityNotFoundException noPhotoPicker) {
                    // Devices without the system photo picker can open the image as a document.
                }
            }
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(intent, 1);
        };
        if (photo != null && dirty) {
            new AlertDialog.Builder(this).setTitle("打开另一张照片？")
                    .setMessage("当前修改还未保存。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("打开照片", (dialog, button) -> picker.run()).show();
        } else {
            picker.run();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK && data != null) readPhoto(data.getData());
        if (request == ALLOW_INSTALL_SOURCE) {
            requestingInstallAccess = false;
            if (updateDownload != null && getPackageManager().canRequestPackageInstalls()) {
                updateDownload.enableAutomaticInstall();
                refreshDownload();
            }
        }
    }

    @Override public void onBackPressed() {
        if (busy) return;
        if (beforeTool != null) {
            finishTool(false);
            return;
        }
        if (beforeAuto != null) {
            cancelAuto();
            return;
        }
        if (photo == null) {
            super.onBackPressed();
        } else if (!dirty) {
            showHome();
        } else {
            new AlertDialog.Builder(this).setTitle("退出这张照片？")
                    .setMessage("当前修改还未保存。")
                    .setNegativeButton("继续编辑", null)
                    .setPositiveButton("退出", (dialog, button) -> showHome()).show();
        }
    }

    private void readPhoto(Uri uri) {
        if (uri == null || busy) return;
        StudioDiagnostics.step("open-photo");
        busy = true;
        showStatus("正在打开照片…");
        worker.execute(() -> {
            try {
                ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), uri);
                Bitmap decoded = ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                    int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                    float scale = Math.min(1, 4096f / Math.max(width, height));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                    decoder.setTargetSize(Math.max(1, Math.round(width * scale)),
                            Math.max(1, Math.round(height * scale)));
                });
                StudioDiagnostics.step("photo-opened " + decoded.getWidth() + "x" + decoded.getHeight());
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    photo = decoded;
                    edit = nextPhotoStyle();
                    beforeTool = beforeAuto = autoUndo = autoRedo = null;
                    undoStack.clear();
                    redoStack.clear();
                    tab = EDIT;
                    editTool = CROP;
                    tone = 0;
                    correctionPreview = false;
                    savedFilename = null;
                    dirty = busy = false;
                    showEditor();
                });
            } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                StudioDiagnostics.failure("open-failed", failure);
                runOnUiThread(() -> {
                    busy = false;
                    showStatus("无法打开此图片");
                    Toast.makeText(this, "无法打开此图片", Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void savePhoto() {
        if (photo == null || busy || beforeAuto != null || beforeTool != null) return;
        if (savedFilename != null && !dirty) {
            showSaved();
            return;
        }
        StudioDiagnostics.step("save-photo");
        busy = true;
        showStatus("正在保存…");
        Bitmap input = photo;
        PhotoEdit settings = edit.copy();
        Typeface font = typeface(settings.font);
        String requestedFilename = filenameFor(settings.caption, LocalDate.now());
        worker.execute(() -> {
            Uri uri = null;
            Bitmap output = null;
            try {
                RectF bounds = settings.outputRect(input);
                int width = Math.max(1, Math.round(bounds.width()));
                int height = Math.max(1, Math.round(bounds.height()));
                StudioDiagnostics.step("render-export " + width + "x" + height);
                output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(output);
                canvas.scale(width / bounds.width(), height / bounds.height());
                settings.render(canvas, input, font, true);

                ContentValues media = new ContentValues();
                media.put(MediaStore.Images.Media.DISPLAY_NAME, requestedFilename);
                media.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                media.put(MediaStore.Images.Media.RELATIVE_PATH, ALBUM);
                media.put(MediaStore.Images.Media.IS_PENDING, 1);
                ContentResolver store = getContentResolver();
                uri = store.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, media);
                if (uri == null) throw new IOException("No media item");
                try (OutputStream stream = store.openOutputStream(uri)) {
                    if (stream == null || !output.compress(Bitmap.CompressFormat.JPEG, 96, stream)) {
                        throw new IOException("Could not write JPEG");
                    }
                }
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.Images.Media.IS_PENDING, 0);
                if (store.update(uri, ready, null, null) != 1) throw new IOException("Could not publish JPEG");
                StudioDiagnostics.step("photo-saved");
                String filename = displayName(store, uri, requestedFilename);
                runOnUiThread(() -> {
                    busy = false;
                    savedFilename = filename;
                    dirty = false;
                    if (!isDestroyed()) {
                        savedCount++;
                        rememberStyle(settings);
                        showStatus(batchStatus());
                        showSaved();
                    }
                });
            } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                StudioDiagnostics.failure("save-failed", failure);
                if (uri != null) {
                    try { getContentResolver().delete(uri, null, null); }
                    catch (RuntimeException ignored) { }
                }
                runOnUiThread(() -> {
                    busy = false;
                    showStatus("保存失败");
                    if (!isDestroyed()) Toast.makeText(this, "保存失败，请检查手机存储空间", Toast.LENGTH_LONG).show();
                });
            } finally {
                if (output != null) output.recycle();
            }
        });
    }

    private void autoEdit() {
        if (photo == null || busy || beforeAuto != null || beforeTool != null) return;
        StudioDiagnostics.step("auto-edit");
        busy = true;
        showStatus("正在识别画纸…");
        Bitmap input = photo;
        PhotoEdit settings = edit.copy();
        worker.execute(() -> {
            PaperCorrection found = null;
            Bitmap preview = input;
            try {
                float inputWidth = settings.inputWidth(input), inputHeight = settings.inputHeight(input);
                float scale = Math.min(1, 640f / Math.max(inputWidth, inputHeight));
                int width = Math.max(1, Math.round(inputWidth * scale));
                int height = Math.max(1, Math.round(inputHeight * scale));
                preview = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(preview);
                canvas.scale(width / inputWidth, height / inputHeight);
                settings.drawInput(canvas, input, false, new Paint(Paint.FILTER_BITMAP_FLAG));
                int[] pixels = new int[width * height];
                preview.getPixels(pixels, 0, width, 0, 0, width, height);
                found = PaperCorrection.fromDetectedCorners(PaperEdgeDetector.detect(pixels, width, height));
            } catch (RuntimeException | OutOfMemoryError failure) {
                StudioDiagnostics.failure("auto-edit-failed", failure);
            } finally {
                if (preview != input) preview.recycle();
            }
            PaperCorrection result = found;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = false;
                showStatus(batchStatus());
                if (result == null) {
                    new AlertDialog.Builder(this).setTitle("未找到清晰的画纸四角")
                            .setMessage("可以拖动四角，手动对齐画纸边缘。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("手动矫正", (dialog, action) -> {
                                showAutoReview(null);
                            }).show();
                    return;
                }
                showAutoReview(result);
            });
        });
    }

    private void showAutoReview(PaperCorrection correction) {
        beforeAuto = edit;
        beforeAutoTab = tab;
        beforeAutoTool = editTool;
        beforeAutoGuidePreview = correctionPreview;
        edit = edit.copy();
        edit.correction = correction;
        edit.angle = 0;
        edit.crop.set(0, 0, 1, 1);
        edit.circleX = edit.circleY = .5f;
        edit.circleZoom = 100;
        if (edit.frame == 0) edit.frame = PhotoEdit.BLACK_FRAME;
        tab = EDIT;
        editTool = CORRECT;
        correctionPreview = correction != null;
        showStatus("核对裁切");
        updatePanel();
    }

    private void cancelAuto() {
        if (beforeAuto == null) return;
        edit = beforeAuto;
        beforeAuto = null;
        tab = beforeAutoTab;
        editTool = beforeAutoTool;
        correctionPreview = beforeAutoGuidePreview;
        showStatus(batchStatus());
        updatePanel();
    }

    private void applyAuto() {
        StudioDiagnostics.step("apply-auto-edit");
        autoUndo = beforeAuto;
        autoRedo = null;
        autoUndoTab = beforeAutoTab;
        autoUndoTool = beforeAutoTool;
        autoUndoGuidePreview = beforeAutoGuidePreview;
        beforeAutoDirty = dirty;
        beforeAuto = null;
        edit.applyGeometry(photo);
        addUndo(autoUndo);
        tab = FRAME;
        updatePanel();
    }

    private static String filenameFor(String caption, LocalDate date) {
        String name = caption.replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]+", " ")
                .replaceAll("[\\p{Z}\\s]+", " ").replaceAll("^[. ]+|[. ]+$", "");
        if (name.isEmpty()) name = "一画室";
        int length = name.codePointCount(0, name.length());
        if (length > 50) name = name.substring(0, name.offsetByCodePoints(0, 50)).trim();
        return name + " " + FILE_DATE.format(date) + ".jpg";
    }

    private static String displayName(ContentResolver store, Uri uri, String fallback) {
        try (Cursor row = store.query(uri, new String[]{MediaStore.Images.Media.DISPLAY_NAME}, null, null, null)) {
            if (row != null && row.moveToFirst() && !row.isNull(0)) return row.getString(0);
        } catch (RuntimeException ignored) {
            // The JPEG is already published even if its display name cannot be read back.
        }
        return fallback;
    }

    private void repair(Path stroke, float diameter) {
        if (busy || edit.retouches.size() >= 36) {
            if (!busy) Toast.makeText(this, "这张照片的修补笔画已达上限", Toast.LENGTH_SHORT).show();
            return;
        }
        StudioDiagnostics.step("retouch");
        busy = true;
        showStatus("正在修补…");
        Bitmap input = photo;
        List<RetouchPatch> previous = new java.util.ArrayList<>(edit.retouches);
        worker.execute(() -> {
            RetouchPatch patch;
            try {
                patch = RetouchPatch.fill(input, previous, stroke, diameter);
            } catch (RuntimeException | OutOfMemoryError failure) {
                StudioDiagnostics.failure("retouch-failed", failure);
                patch = null;
            }
            RetouchPatch result = patch;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = false;
                if (result != null) {
                    change(() -> edit.retouches.add(result));
                } else {
                    showStatus(batchStatus());
                    Toast.makeText(this, "这笔未能修补，请缩小涂抹范围", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void showSaved() {
        new AlertDialog.Builder(this).setTitle("已保存到相册")
                .setMessage(savedFilename + "\n" + batchStatus() + "　·　" + ALBUM)
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("开始下一张", (dialog, button) -> pickPhoto()).show();
    }

    private String batchStatus() { return "已保存 " + savedCount + " 张"; }

    private PhotoEdit nextPhotoStyle() {
        SharedPreferences style = getSharedPreferences("photo_style", MODE_PRIVATE);
        PhotoEdit next = new PhotoEdit();
        next.frame = style.getInt("frame", 0);
        next.frameWidth = style.getInt("frameWidth", next.frameWidth);
        next.font = style.getInt("font", 0);
        next.textColor = style.getInt("textColor", 0);
        next.textSize = style.getInt("textSize", next.textSize);
        next.textX = style.getFloat("textX", next.textX);
        next.textY = style.getFloat("textY", next.textY);
        return next;
    }

    private void rememberStyle(PhotoEdit style) {
        getSharedPreferences("photo_style", MODE_PRIVATE).edit()
                .putInt("frame", style.frame).putInt("frameWidth", style.frameWidth)
                .putInt("font", style.font).putInt("textColor", style.textColor).putInt("textSize", style.textSize)
                .putFloat("textX", style.textX).putFloat("textY", style.textY).apply();
    }

    private void showHome() {
        photo = null;
        preview = null;
        if (gallery == null) gallery = BitmapFactory.decodeResource(getResources(), R.drawable.studio_gallery);
        home = new GalleryHome(this, gallery, typeface(1), version, this::pickPhoto, this::showPrivacy,
                this::showVersion, this::showDiagnostics);
        setStudioContent(home, GalleryHome.WALL_TOP, GalleryHome.WALL_BOTTOM);
        refreshDownload();
    }

    private void showEditor() {
        home = null;
        if (versionDialog != null) versionDialog.dismiss();
        page = column();
        page.setBackgroundColor(PAPER);
        toolbar = row();
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(9), 0, dp(9), 0);
        pick = button("选图", false, this::pickPhoto);
        toolbar.addView(pick, new LinearLayout.LayoutParams(dp(48), dp(36)));
        title = label(batchStatus(), 15, INK, true);
        title.setGravity(Gravity.CENTER);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
        undo = button("撤销", false, () -> history(undoStack, redoStack));
        undo.setContentDescription("撤销");
        toolbar.addView(undo, new LinearLayout.LayoutParams(dp(43), dp(39)));
        redo = button("重做", false, () -> history(redoStack, undoStack));
        redo.setContentDescription("重做");
        toolbar.addView(redo, new LinearLayout.LayoutParams(dp(43), dp(39)));
        save = button("保存成品", true, this::savePhoto);
        toolbar.addView(save, new LinearLayout.LayoutParams(dp(75), dp(38)));
        page.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(55)));
        preview = new CanvasView();
        page.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        shortcuts = row();
        shortcuts.setPadding(dp(12), dp(4), dp(12), dp(3));
        TextView auto = button("一键修图", true, this::autoEdit);
        shortcuts.addView(auto, new LinearLayout.LayoutParams(0, -1, 1));
        undoAuto = button("撤销一键修图", false, () -> history(undoStack, redoStack));
        LinearLayout.LayoutParams undoSize = new LinearLayout.LayoutParams(dp(106), -1);
        undoSize.leftMargin = dp(5);
        shortcuts.addView(undoAuto, undoSize);
        page.addView(shortcuts, new LinearLayout.LayoutParams(-1, dp(48)));
        panel = column();
        panel.setPadding(dp(12), dp(8), dp(12), dp(4));
        page.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        View rule = new View(this);
        rule.setBackgroundColor(HAIRLINE);
        page.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));
        tabs = row();
        tabs.setPaddingRelative(dp(12), dp(5), dp(12), dp(5));
        page.addView(tabs, new LinearLayout.LayoutParams(-1, dp(58)));
        setStudioContent(page, PAPER, PAPER);
        updatePanel();
        updateActions();
    }

    private void showPrivacy() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.privacy_title)
                .setMessage(R.string.privacy_summary)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void showDiagnostics() {
        final String report;
        try {
            report = StudioDiagnostics.report();
        } catch (IOException | RuntimeException failure) {
            Toast.makeText(this, "无法读取本机诊断日志", Toast.LENGTH_SHORT).show();
            return;
        }
        if (report.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("诊断日志").setMessage("暂无本机记录")
                    .setPositiveButton("关闭", null).show();
            return;
        }
        TextView lines = new TextView(this);
        lines.setTypeface(Typeface.MONOSPACE);
        lines.setTextSize(12);
        lines.setPadding(dp(20), dp(12), dp(20), dp(12));
        lines.setTextIsSelectable(true);
        lines.setText(report);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(lines);
        scroll.setFocusable(false);
        new AlertDialog.Builder(this).setTitle("诊断日志")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .setPositiveButton("复制日志", (dialog, button) -> {
                    ClipData clip = ClipData.newPlainText("一画室修图诊断日志", report);
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        android.os.PersistableBundle extras = new android.os.PersistableBundle();
                        extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                        clip.getDescription().setExtras(extras);
                    }
                    getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                    if (android.os.Build.VERSION.SDK_INT < 33) {
                        Toast.makeText(this, "已复制日志", Toast.LENGTH_SHORT).show();
                    }
                }).show();
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void showVersion() {
        LinearLayout progressContainer = column();
        progressContainer.setPadding(dp(24), 0, dp(24), dp(12));
        updateProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        updateProgress.setMax(100);
        updateProgress.setContentDescription("更新下载进度");
        progressContainer.addView(updateProgress, new LinearLayout.LayoutParams(-1, dp(12)));
        versionDialog = new AlertDialog.Builder(this)
                .setTitle("当前版本 v" + version)
                .setMessage(getString(R.string.version_notes))
                .setView(progressContainer)
                .setNegativeButton("关闭", null)
                .setPositiveButton("检查更新", null)
                .create();
        versionDialog.setOnDismissListener(dialog -> {
            if (versionDialog == dialog) {
                versionDialog = null;
                updateProgress = null;
            }
        });
        versionDialog.show();
        updateVersionDialog();
        versionDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (verifiedUpdate != null) installUpdate();
            else if (availableUpdate != null && updateDownload == null) downloadUpdate();
            else if (updateDownload == null) checkForUpdate();
        });
    }

    private void updateVersionDialog() {
        String status = updateStatus();
        if (home != null) {
            home.showUpdate(status != null ? status + "  ›"
                    : availableUpdate == null ? "" : "发现新版本 " + availableUpdate.tag + "  ›");
        }
        if (versionDialog == null) return;
        Button action = versionDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (verifiedUpdate != null) action.setText("安装更新");
        else if (updateDownload != null) action.setText("下载中…");
        else if (availableUpdate != null) action.setText("下载并安装");
        else action.setText(checkingUpdate ? "正在检查…" : "检查更新");
        action.setEnabled(verifiedUpdate != null || updateDownload == null && !checkingUpdate);
        String notes = getString(R.string.version_notes);
        if (status != null) notes += "\n\n" + status;
        else if (availableUpdate != null) notes += "\n\nGitHub 已发布 " + availableUpdate.tag;
        versionDialog.setMessage(notes);
        boolean downloading = updateDownload != null && verifiedUpdate == null;
        ((View) updateProgress.getParent()).setVisibility(downloading ? View.VISIBLE : View.GONE);
        if (downloading) updateProgress.setProgress(downloadState == null ? 0 : downloadState.percent);
    }

    private void checkForUpdate() {
        if (checkingUpdate) return;
        checkingUpdate = true;
        updateVersionDialog();
        updateWorker.execute(() -> {
            ReleaseUpdate update = ReleaseUpdate.check(version);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                checkingUpdate = false;
                availableUpdate = update;
                updateVersionDialog();
            });
        });
    }

    private String updateStatus() {
        if (updateDownload == null) return null;
        if (verifiedUpdate != null) return "可安装 " + updateDownload.tag;
        if (downloadState != null && downloadState.status == DownloadManager.STATUS_SUCCESSFUL) return "正在验证更新…";
        if (downloadState != null && downloadState.status == DownloadManager.STATUS_PAUSED) return "下载暂停，等待连接…";
        return "正在下载 " + updateDownload.tag + " · " + (downloadState == null ? 0 : downloadState.percent) + "%";
    }

    private void downloadUpdate() {
        try {
            updateDownload = UpdateDownload.start(this, availableUpdate);
        } catch (RuntimeException failure) {
            Toast.makeText(this, "无法开始下载，请检查存储空间", Toast.LENGTH_LONG).show();
            return;
        }
        refreshDownload();
    }

    private void refreshDownload() {
        updateHandler.removeCallbacks(updateTick);
        if (updateDownload == null) {
            updateVersionDialog();
            return;
        }
        downloadState = updateDownload.state();
        if (downloadState.status == DownloadManager.STATUS_FAILED) {
            discardDownload("更新下载失败，请重试");
            return;
        }
        updateVersionDialog();
        if (downloadState.status == DownloadManager.STATUS_SUCCESSFUL) {
            if (verifiedUpdate == null && !verifyingUpdate) verifyDownload();
            else if (verifiedUpdate != null && updateDownload.installAutomatically()) installUpdate();
        } else if (resumed) {
            updateHandler.postDelayed(updateTick, 700);
        }
    }

    private void verifyDownload() {
        verifyingUpdate = true;
        UpdateDownload download = updateDownload;
        updateWorker.execute(() -> {
            Uri apk = download.verifiedApk(installedPackage);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || updateDownload != download) return;
                verifyingUpdate = false;
                if (apk == null) {
                    discardDownload("更新安装包验证失败，请重新下载");
                    return;
                }
                verifiedUpdate = apk;
                updateVersionDialog();
                if (download.installAutomatically()) installUpdate();
            });
        });
    }

    private void discardDownload(String message) {
        updateDownload.remove();
        updateDownload = null;
        downloadState = null;
        verifiedUpdate = null;
        updateVersionDialog();
        if (resumed && home != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void installUpdate() {
        if (!resumed || home == null || busy || requestingInstallAccess || verifiedUpdate == null) return;
        updateDownload.pauseAutomaticInstall();
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivityForResult(settings, ALLOW_INSTALL_SOURCE);
                requestingInstallAccess = true;
                return;
            }
            Intent install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(verifiedUpdate, UpdateDownload.APK_TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
            if (versionDialog != null) versionDialog.dismiss();
        } catch (ActivityNotFoundException | SecurityException failure) {
            Toast.makeText(this, "无法打开系统安装页面", Toast.LENGTH_LONG).show();
        }
    }

    private void setStudioContent(View content, int topColor, int bottomColor) {
        if (android.os.Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(topColor);
            getWindow().setNavigationBarColor(bottomColor);
            setContentView(content);
            return;
        }
        FrameLayout safeArea = new FrameLayout(this);
        safeArea.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topColor, bottomColor}));
        safeArea.addView(content, new FrameLayout.LayoutParams(-1, -1));
        safeArea.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(safeArea);
    }

    private void showStatus(String text) {
        if (title != null) title.setText(text);
        if (save != null && photo != null) save.setEnabled(!busy && beforeAuto == null && beforeTool == null);
    }

    private void checkpoint() {
        if (beforeTool == null) addUndo(edit.copy());
    }

    private void addUndo(PhotoEdit previous) {
        undoStack.push(previous);
        if (undoStack.size() > 30) undoStack.removeLast();
        redoStack.clear();
        dirty = true;
        showStatus(batchStatus());
        updateActions();
    }

    private void history(ArrayDeque<PhotoEdit> from, ArrayDeque<PhotoEdit> to) {
        if (from.isEmpty() || busy) return;
        PhotoEdit target = from.pop();
        if (autoUndo != null && target == autoUndo) {
            autoRedo = edit.copy();
            to.push(autoRedo);
            edit = target.copy();
            dirty = beforeAutoDirty;
            tab = autoUndoTab;
            editTool = autoUndoTool;
            correctionPreview = autoUndoGuidePreview;
        } else {
            boolean redoAuto = autoRedo != null && target == autoRedo;
            to.push(redoAuto ? autoUndo : edit.copy());
            edit = target.copy();
            dirty = true;
            if (redoAuto) tab = FRAME;
        }
        updatePanel();
    }

    private void updateActions() {
        if (undo == null) return;
        boolean manual = beforeTool != null;
        boolean reviewing = beforeAuto != null || manual;
        pick.setVisibility(manual ? View.GONE : View.VISIBLE);
        save.setVisibility(reviewing ? View.GONE : View.VISIBLE);
        undo.setVisibility(manual ? View.GONE : View.VISIBLE);
        redo.setVisibility(manual ? View.GONE : View.VISIBLE);
        pick.setEnabled(!reviewing && !busy);
        boolean showShortcuts = !reviewing && tab == EDIT;
        shortcuts.setVisibility(showShortcuts ? View.VISIBLE : View.GONE);
        undoAuto.setVisibility(showShortcuts && autoUndo != null && undoStack.peek() == autoUndo ? View.VISIBLE : View.GONE);
        undo.setEnabled(!reviewing && !undoStack.isEmpty());
        undo.setAlpha(undo.isEnabled() ? 1 : .36f);
        redo.setEnabled(!reviewing && !redoStack.isEmpty());
        redo.setAlpha(redo.isEnabled() ? 1 : .36f);
        save.setEnabled(!reviewing && !busy);
    }

    private void change(Runnable action) {
        if (busy) return;
        checkpoint();
        action.run();
        updatePanel();
    }

    private void updatePanel() {
        panel.removeAllViews();
        tabs.removeAllViews();
        preview.setContentDescription("照片预览");
        tabs.setVisibility(beforeAuto == null && beforeTool == null ? View.VISIBLE : View.GONE);
        if (beforeAuto != null) {
            panel.addView(label(correctionPreview ? "核对画纸是否裁完整" : "拖动四角对齐画纸边缘",
                    14, INK, true), new LinearLayout.LayoutParams(-1, dp(35)));
            LinearLayout actions = row();
            addSmallButton(actions, "取消", false, this::cancelAuto);
            addSmallButton(actions, correctionPreview ? "调整四角" : "预览结果", false, () -> {
                correctionPreview = !correctionPreview;
                updatePanel();
            });
            autoApply = addSmallButton(actions, "应用修图", true, this::applyAuto);
            setAutoApplyEnabled();
            panel.addView(actions, new LinearLayout.LayoutParams(-1, dp(44)));
            updateActions();
            preview.invalidate();
            return;
        }
        if (beforeTool != null) {
            showEditTools();
            LinearLayout actions = row();
            addSmallButton(actions, "×  取消", false, () -> finishTool(false)).setContentDescription("取消当前步骤");
            addSmallButton(actions, "✓  应用", true, () -> finishTool(true)).setContentDescription("应用当前步骤");
            panel.addView(actions, new LinearLayout.LayoutParams(-1, dp(48)));
            updateActions();
            preview.invalidate();
            return;
        }
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            boolean selected = i == tab;
            TextView tool = button(TABS[i], selected, () -> {
                tab = index;
                StudioDiagnostics.step("tool-tab=" + TABS[index]);
                updatePanel();
            });
            tool.setSelected(selected);
            GradientDrawable tile = rounded(selected ? 0xffffe49b : 0xfff6f0e5, 13);
            tile.setStroke(dp(1), selected ? 0xffddba65 : 0xffeae0d1);
            tool.setBackground(new RippleDrawable(ColorStateList.valueOf(0x227f5616), tile, null));
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) slot.setMarginStart(dp(6));
            tabs.addView(tool, slot);
        }
        switch (tab) {
            case EDIT:
                choices(EDIT_TOOLS, -1, this::startTool);
                break;
            case TONE:
                choices(TONES, tone, index -> { tone = index; updatePanel(); });
                slider(TONES[tone], -100, 100, toneValue(), false, this::setTone);
                break;
            case RETOUCH:
                panel.addView(label("轻点或涂过污渍，松手后修补", 13, INK, true), new LinearLayout.LayoutParams(-1, dp(31)));
                showBrushSize();
                break;
            case FRAME:
                frameChoices();
                if (edit.frame != 0) slider("边框宽度", 35, 175, edit.frameWidth, false, value -> edit.frameWidth = value);
                if (edit.frame == PhotoEdit.ROUND_FRAME) {
                    slider("画面缩放", PhotoEdit.MIN_CIRCLE_ZOOM, PhotoEdit.MAX_CIRCLE_ZOOM,
                            edit.circleZoom, false, value -> edit.circleZoom = value);
                    panel.addView(label("双指缩放或拖动画面", 12, MUTED, false), new LinearLayout.LayoutParams(-1, dp(24)));
                }
                break;
            case CAPTION:
                LinearLayout textTools = row();
                String textLabel = edit.caption.isEmpty() ? "输入学生姓名" : edit.caption.replace('\n', ' ');
                TextView captionButton = button(textLabel, true, this::editCaption);
                captionButton.setContentDescription(edit.caption.isEmpty() ? textLabel : "修改署名");
                captionButton.setSingleLine();
                captionButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
                panel.addView(captionButton, new LinearLayout.LayoutParams(-1, dp(39)));
                addSmallButton(textTools, PhotoEdit.FONT_NAMES[edit.font] + " ▾", false, this::chooseFont);
                addSmallButton(textTools, "颜色 ▾", false, this::chooseColor);
                panel.addView(textTools, new LinearLayout.LayoutParams(-1, dp(41)));
                slider("字号", 2, 22, edit.textSize, false, value -> edit.textSize = value);
                if (!edit.caption.isEmpty()) {
                    preview.setContentDescription("照片预览，可拖动署名调整位置");
                }
                break;
        }
        updateActions();
        preview.invalidate();
    }

    private void setAutoApplyEnabled() {
        boolean hasCorners = edit.correction != null;
        autoApply.setEnabled(hasCorners);
        autoApply.setAlpha(hasCorners ? 1 : .40f);
    }

    private void startTool(int index) {
        StudioDiagnostics.step("begin-geometry=" + EDIT_TOOLS[index]);
        beforeTool = edit;
        edit = edit.copy();
        editTool = index;
        correctionPreview = false;
        showStatus(EDIT_TOOLS[index]);
        updatePanel();
    }

    private void finishTool(boolean apply) {
        if (beforeTool == null) return;
        StudioDiagnostics.step((apply ? "apply-geometry=" : "cancel-geometry=") + EDIT_TOOLS[editTool]);
        PhotoEdit previous = beforeTool;
        beforeTool = null;
        correctionPreview = false;
        if (apply && edit.hasDraftGeometry()) {
            edit.applyGeometry(photo);
            addUndo(previous);
        } else {
            edit = previous;
        }
        showStatus(batchStatus());
        updatePanel();
    }

    private void showEditTools() {
        if (editTool == ROTATE) {
            slider("微调角度", -450, 450, Math.round(edit.angle * 10), true, value -> edit.angle = value / 10f);
            choices(new String[]{"左转 90°", "右转 90°", "重置角度"}, -1, index -> change(() -> {
                if (index == 2) {
                    edit.quarterTurns = 0;
                    edit.angle = 0;
                } else {
                    edit.quarterTurns = Math.floorMod(edit.quarterTurns + (index == 0 ? -1 : 1), 4);
                }
                edit.crop.set(0, 0, 1, 1);
            }));
        } else if (editTool == CROP) {
            TextView cropSize = label(cropDimensions(), 13, INK, false);
            cropSize.setTag("cropSize");
            panel.addView(cropSize, new LinearLayout.LayoutParams(-1, dp(35)));
            choices(new String[]{"原始", "1:1", "3:4", "2:3", "4:5", "4:3"}, -1,
                    index -> setCropRatio(new float[]{0, 1, .75f, 2f / 3f, .8f, 4f / 3f}[index]));
        } else {
            String hint = correctionPreview ? "已拉正的预览" : "把四个角拖到画纸边角";
            panel.addView(label(hint, 13, INK, true), new LinearLayout.LayoutParams(-1, dp(35)));
            choices(new String[]{correctionPreview ? "调整四角" : "预览矫正", "重置矫正"}, -1, index -> {
                if (index == 0) {
                    correctionPreview = !correctionPreview;
                    updatePanel();
                } else if (edit.correction != null) {
                    correctionPreview = false;
                    change(() -> { edit.correction = null; edit.crop.set(0, 0, 1, 1); });
                }
            });
        }
    }

    private String cropDimensions() {
        RectF crop = edit.photoRect(photo);
        return Math.round(crop.width()) + " × " + Math.round(crop.height()) + " 像素　·　拖动边线裁剪";
    }

    private int toneValue() {
        switch (tone) {
            case 0: return edit.exposure;
            case 1: return edit.brightness;
            case 2: return edit.contrast;
            case 3: return edit.saturation;
            default: return edit.warmth;
        }
    }

    private void setTone(int value) {
        switch (tone) {
            case 0: edit.exposure = value; break;
            case 1: edit.brightness = value; break;
            case 2: edit.contrast = value; break;
            case 3: edit.saturation = value; break;
            default: edit.warmth = value; break;
        }
    }

    private void slider(String heading, int low, int high, int value, boolean angle, IntConsumer listener) {
        LinearLayout info = row();
        TextView name = label(heading, 13, INK, true);
        info.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        TextView amount = label(number(value, angle), 13, MUTED, false);
        info.addView(amount);
        panel.addView(info, new LinearLayout.LayoutParams(-1, dp(23)));
        SeekBar seek = seekBar(heading, low, high, value, true, changed -> {
            listener.accept(changed);
            amount.setText(number(changed, angle));
        });
        panel.addView(seek, new LinearLayout.LayoutParams(-1, dp(44)));
    }

    private void showBrushSize() {
        LinearLayout controls = row();
        controls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout settings = column();
        String heading = "笔刷大小";
        settings.addView(label(heading, 13, INK, true), new LinearLayout.LayoutParams(-1, -2));
        View sample = new BrushSample();
        SeekBar seek = seekBar(heading, BRUSH_MIN, BRUSH_MAX, brushSize, false, value -> {
            brushSize = value;
            sample.invalidate();
        });
        settings.addView(seek, new LinearLayout.LayoutParams(-1, dp(44)));
        controls.addView(settings, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams previewSlot = new LinearLayout.LayoutParams(dp(78), dp(78));
        previewSlot.setMarginStart(dp(8));
        controls.addView(sample, previewSlot);
        panel.addView(controls, new LinearLayout.LayoutParams(-1, -2));
    }

    private SeekBar seekBar(String heading, int low, int high, int value, boolean record, IntConsumer listener) {
        SeekBar seek = new SeekBar(this);
        seek.setContentDescription(heading);
        seek.setMax(high - low);
        seek.setProgress(value - low);
        seek.setThumbTintList(ColorStateList.valueOf(0xff8a6416));
        seek.setProgressTintList(ColorStateList.valueOf(0xffaa7b22));
        seek.setPadding(dp(14), 0, dp(14), 0);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean tracking;
            @Override public void onStartTrackingTouch(SeekBar bar) {
                if (!busy && record) checkpoint();
                tracking = true;
            }
            @Override public void onStopTrackingTouch(SeekBar bar) { tracking = false; }
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                if (!user || busy) return;
                if (!tracking && record) checkpoint();
                listener.accept(progress + low);
                preview.invalidate();
            }
        });
        return seek;
    }

    private static String number(int value, boolean angle) {
        if (angle) return String.format(Locale.ROOT, "%.1f°", value / 10f);
        return Integer.toString(value);
    }

    private void setCropRatio(float ratio) {
        change(() -> {
            float width = edit.width(photo);
            float height = edit.height(photo);
            float useWidth = ratio == 0 ? 1 : Math.min(1, height * ratio / width);
            float useHeight = ratio == 0 ? 1 : Math.min(1, width / (height * ratio));
            edit.crop.set((1 - useWidth) / 2, (1 - useHeight) / 2, (1 + useWidth) / 2, (1 + useHeight) / 2);
        });
    }

    private void frameChoices() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout items = row();
        scroll.addView(items);
        int[] order = {0, PhotoEdit.BLACK_FRAME, PhotoEdit.ROUND_FRAME, 2, 3, 4, 5, 6, 7};
        for (int index : order) {
            TextView tile = button(PhotoEdit.FRAMES[index], index == edit.frame,
                    () -> change(() -> edit.frame = index));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(index == PhotoEdit.BLACK_FRAME ? 106 : 77), dp(48));
            size.rightMargin = dp(4);
            items.addView(tile, size);
        }
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, dp(55)));
        for (int i = 3; i < order.length; i++) {
            if (order[i] == edit.frame) {
                View selected = items.getChildAt(i);
                scroll.post(() -> scroll.scrollTo(selected.getLeft(), 0));
                break;
            }
        }
    }

    private void editCaption() {
        if (busy) return;
        EditText field = new EditText(this);
        field.setHint("输入署名或说明");
        field.setText(edit.caption);
        field.setTextSize(19);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        field.setMaxLines(4);
        field.setSelectAllOnFocus(true);
        LinearLayout input = column();
        input.setPadding(dp(25), dp(5), dp(25), dp(8));
        input.addView(field, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("署名").setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("完成", (box, action) -> {
                    String caption = field.getText().toString().trim();
                    if (caption.split("\n", -1).length > 4) {
                        caption = String.join("\n", java.util.Arrays.copyOf(caption.split("\n"), 4));
                    }
                    String result = caption;
                    if (!edit.caption.equals(result)) change(() -> edit.caption = result);
                }).create();
        dialog.setOnShowListener(unused -> {
            field.requestFocus();
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            field.post(() -> getSystemService(InputMethodManager.class).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT));
        });
        dialog.show();
    }

    private void chooseFont() {
        new AlertDialog.Builder(this).setTitle("离线字体")
                .setSingleChoiceItems(PhotoEdit.FONT_NAMES, edit.font, (dialog, index) -> {
                    try {
                        typeface(index);
                    } catch (RuntimeException failure) {
                        Toast.makeText(this, "无法加载这个字体", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    dialog.dismiss();
                    if (edit.font != index) change(() -> edit.font = index);
                }).setNegativeButton("取消", null).show();
    }

    private void chooseColor() {
        String[] labels = {"白色", "黑色", "深棕", "朱红", "金色"};
        new AlertDialog.Builder(this).setTitle("文字颜色")
                .setSingleChoiceItems(labels, edit.textColor, (dialog, index) -> {
                    dialog.dismiss();
                    if (edit.textColor != index) change(() -> edit.textColor = index);
                }).setNegativeButton("取消", null).show();
    }

    private Typeface typeface(int font) {
        if (typefaces[font] == null) {
            typefaces[font] = Typeface.createFromAsset(getAssets(), "fonts/" + PhotoEdit.FONT_FILES[font] + ".ttf");
        }
        return typefaces[font];
    }

    private void choices(String[] labels, int selection, IntConsumer clicked) {
        LinearLayout options = row();
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            addSmallButton(options, labels[i], i == selection, () -> clicked.accept(index));
        }
        panel.addView(options, new LinearLayout.LayoutParams(-1, dp(42)));
    }

    private TextView addSmallButton(LinearLayout options, String name, boolean selected, Runnable click) {
        TextView button = button(name, selected, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
        params.setMargins(dp(2), dp(2), dp(2), dp(3));
        options.addView(button, params);
        return button;
    }

    private TextView button(String text, boolean selected, Runnable action) {
        TextView view = label(text, 13, INK, selected);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(3), 0, dp(3), 0);
        view.setBackground(rounded(selected ? GOLD : 0xfff4eee3, 11));
        view.setOnClickListener(clicked -> { if (!busy) action.run(); });
        return view;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private LinearLayout row() { return new LinearLayout(this); }
    private LinearLayout column() {
        LinearLayout layout = row();
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private GradientDrawable rounded(int color, float radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private float brushDiameter() { return dp(brushSize); }

    private final class BrushSample extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        BrushSample() {
            super(MainActivity.this);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setBackground(rounded(0xfff6f0e5, 13));
        }

        @Override protected void onDraw(Canvas canvas) {
            float radius = brushDiameter() / 2;
            float x = getWidth() / 2f, y = getHeight() / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(BRUSH_GUIDE);
            canvas.drawCircle(x, y, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(0xff95671a);
            float outline = dp(1);
            paint.setStrokeWidth(outline);
            canvas.drawCircle(x, y, radius - outline / 2, paint);
        }
    }

    private final class CanvasView extends View {
        private final Paint guide = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final PathEffect rotationDashes = new DashPathEffect(new float[]{dp(6), dp(4)}, 0);
        private final Paint pixels = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF shown = new RectF();
        private final RectF initialCrop = new RectF();
        private final Path brush = new Path();
        private final Matrix screenToSource = new Matrix();
        private float sx, sy;
        private float initialCircleX, initialCircleY;
        private float pinchSpan, pinchZoom, pinchSourceX, pinchSourceY;
        private boolean pinched;
        private float displayScale;
        private int handle;
        private boolean cornerDragging;
        private float cornerStartX, cornerStartY, fingerX, fingerY;
        private boolean moved, brushing;

        CanvasView() {
            super(MainActivity.this);
            setContentDescription("照片预览");
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(DECK);
            if (photo == null) return;
            boolean crop = isCropping();
            boolean correct = isCorrecting();
            boolean rotate = beforeTool != null && editTool == ROTATE;
            RectF area = correct ? new RectF(0, 0, edit.inputWidth(photo), edit.inputHeight(photo))
                    : crop ? new RectF(0, 0, edit.width(photo), edit.height(photo))
                    : beforeTool != null || tab == RETOUCH ? edit.photoRect(photo) : edit.outputRect(photo);
            int padding = dp(beforeTool != null || correct ? 44 : 24);
            displayScale = Math.max(.01f, Math.min((getWidth() - padding) / area.width(),
                    (getHeight() - dp(22)) / area.height()));
            float width = area.width() * displayScale, height = area.height() * displayScale;
            float left = (getWidth() - width) / 2, top = (getHeight() - height) / 2;
            shown.set(left, top, left + width, top + height);
            canvas.save();
            canvas.clipRect(shown);
            canvas.translate(left, top);
            canvas.scale(displayScale, displayScale);
            canvas.translate(-area.left, -area.top);
            if (correct) {
                edit.drawInput(canvas, photo, true, pixels);
            } else if (beforeTool != null || tab == RETOUCH) {
                edit.image(canvas, photo, true, pixels);
            } else {
                edit.render(canvas, photo, typeface(edit.font), true);
            }
            canvas.restore();
            if (crop) drawCrop(canvas);
            if (correct) drawCorrection(canvas);
            if (rotate) drawRotationGuide(canvas);
            if (tab == RETOUCH) updateBrushTransform(area);
            if (brushing) drawBrush(canvas);
        }

        private boolean isCropping() { return beforeTool != null && editTool == CROP; }
        private boolean isCorrecting() {
            return (beforeAuto != null || beforeTool != null && editTool == CORRECT) && !correctionPreview;
        }

        private void drawRotationGuide(Canvas canvas) {
            RectF grid = new RectF(shown);
            grid.inset(dp(3), dp(3));
            if (grid.isEmpty()) return;
            guide.setStyle(Paint.Style.STROKE);
            guide.setPathEffect(rotationDashes);
            guide.setColor(0xaaffffff);
            guide.setStrokeWidth(dp(1.5f));
            canvas.drawRect(grid, guide);
            guide.setColor(0x77ffffff);
            guide.setStrokeWidth(dp(1));
            for (int i = 1; i < 3; i++) {
                float x = grid.left + grid.width() * i / 3;
                float y = grid.top + grid.height() * i / 3;
                canvas.drawLine(x, grid.top, x, grid.bottom, guide);
                canvas.drawLine(grid.left, y, grid.right, y, guide);
            }
            guide.setPathEffect(null);
            guide.setStyle(Paint.Style.FILL);
        }

        private void updateBrushTransform(RectF area) {
            Matrix sourceToScreen = edit.sourceTransform(photo);
            sourceToScreen.postTranslate(-area.left, -area.top);
            sourceToScreen.postScale(displayScale, displayScale);
            sourceToScreen.postTranslate(shown.left, shown.top);
            sourceToScreen.invert(screenToSource);
        }

        private void drawBrush(Canvas canvas) {
            canvas.save();
            canvas.clipRect(shown);
            guide.setColor(BRUSH_GUIDE);
            guide.setStyle(Paint.Style.STROKE);
            guide.setStrokeCap(Paint.Cap.ROUND);
            guide.setStrokeJoin(Paint.Join.ROUND);
            guide.setStrokeWidth(brushDiameter());
            canvas.drawPath(brush, guide);
            guide.setStyle(Paint.Style.FILL);
            canvas.restore();
        }

        private PaperCorrection guideCorners() {
            return edit.correction == null ? new PaperCorrection() : edit.correction;
        }

        private void drawCorrection(Canvas canvas) {
            PaperCorrection corners = guideCorners();
            Path outline = new Path();
            outline.moveTo(screenX(corners, 0), screenY(corners, 0));
            for (int i = 1; i < 4; i++) outline.lineTo(screenX(corners, i), screenY(corners, i));
            outline.close();
            Path shade = new Path();
            shade.setFillType(Path.FillType.EVEN_ODD);
            shade.addRect(shown, Path.Direction.CW);
            shade.addPath(outline);
            guide.setColor(0x990f0d0a);
            canvas.drawPath(shade, guide);
            guide.setColor(GOLD);
            guide.setStyle(Paint.Style.STROKE);
            guide.setStrokeWidth(dp(2));
            canvas.drawPath(outline, guide);
            guide.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 4; i++) {
                float x = screenX(corners, i), y = screenY(corners, i);
                guide.setColor(INK);
                canvas.drawCircle(x, y, dp(8), guide);
                guide.setColor(GOLD);
                guide.setStrokeWidth(dp(2));
                guide.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(x, y, dp(7), guide);
                guide.setStyle(Paint.Style.FILL);
            }
            if (cornerDragging) drawCornerLoupe(canvas, corners);
        }

        private void drawCornerLoupe(Canvas canvas, PaperCorrection corners) {
            float size = Math.min(dp(116), Math.min(getWidth(), getHeight()) * .42f);
            int margin = dp(10);
            float left = fingerX < getWidth() / 2f ? getWidth() - margin - size : margin;
            float top = fingerY < getHeight() / 2f ? getHeight() - margin - size : margin;
            RectF window = new RectF(left, top, left + size, top + size);
            float x = window.centerX(), y = window.centerY();
            guide.setColor(0xb023211d);
            canvas.drawRoundRect(left - dp(2), top - dp(2), window.right + dp(2), window.bottom + dp(2),
                    dp(12), dp(12), guide);
            canvas.save();
            Path clip = new Path();
            clip.addRoundRect(window, dp(10), dp(10), Path.Direction.CW);
            canvas.clipPath(clip);
            canvas.drawColor(DECK);
            canvas.save();
            canvas.translate(x, y);
            canvas.scale(displayScale * 3.5f, displayScale * 3.5f);
            canvas.translate(-corners.x(handle) * edit.inputWidth(photo), -corners.y(handle) * edit.inputHeight(photo));
            edit.drawInput(canvas, photo, true, pixels);
            canvas.restore();
            drawLoupeCross(canvas, x, y, INK, dp(3));
            drawLoupeCross(canvas, x, y, GOLD, dp(1));
            canvas.restore();
        }

        private void drawLoupeCross(Canvas canvas, float x, float y, int color, float strokeWidth) {
            guide.setColor(color);
            guide.setStrokeWidth(strokeWidth);
            float inner = dp(3), outer = dp(15);
            canvas.drawLine(x - outer, y, x - inner, y, guide);
            canvas.drawLine(x + inner, y, x + outer, y, guide);
            canvas.drawLine(x, y - outer, x, y - inner, guide);
            canvas.drawLine(x, y + inner, x, y + outer, guide);
        }

        private float screenX(PaperCorrection corners, int index) { return shown.left + corners.x(index) * shown.width(); }
        private float screenY(PaperCorrection corners, int index) { return shown.top + corners.y(index) * shown.height(); }

        private void drawCrop(Canvas canvas) {
            RectF area = cropOnScreen();
            guide.setColor(0x990f0d0a);
            canvas.drawRect(shown.left, shown.top, shown.right, area.top, guide);
            canvas.drawRect(shown.left, area.bottom, shown.right, shown.bottom, guide);
            canvas.drawRect(shown.left, area.top, area.left, area.bottom, guide);
            canvas.drawRect(area.right, area.top, shown.right, area.bottom, guide);
            guide.setStrokeWidth(dp(1));
            guide.setColor(0x97ffffff);
            for (int i = 1; i < 3; i++) {
                float x = area.left + area.width() * i / 3;
                float y = area.top + area.height() * i / 3;
                canvas.drawLine(x, area.top, x, area.bottom, guide);
                canvas.drawLine(area.left, y, area.right, y, guide);
            }
            guide.setColor(Color.WHITE);
            guide.setStyle(Paint.Style.STROKE);
            guide.setStrokeWidth(dp(2));
            canvas.drawRect(area, guide);
            guide.setStyle(Paint.Style.FILL);
            for (float x : new float[]{area.left, area.right}) {
                for (float y : new float[]{area.top, area.bottom}) canvas.drawCircle(x, y, dp(5), guide);
            }
        }

        private RectF cropOnScreen() {
            return new RectF(shown.left + edit.crop.left * shown.width(), shown.top + edit.crop.top * shown.height(),
                    shown.left + edit.crop.right * shown.width(), shown.top + edit.crop.bottom * shown.height());
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            if (busy || photo == null) return false;
            if (tab == RETOUCH) return brushTouch(event);
            if (tab == FRAME && edit.frame == PhotoEdit.ROUND_FRAME) return circleTouch(event);
            if (isCorrecting()) return correctionTouch(event);
            if (!isCropping() && (tab != CAPTION || edit.caption.isEmpty())) return false;
            float x = event.getX(), y = event.getY();
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                sx = x;
                sy = y;
                moved = false;
                if (tab == CAPTION) return shown.contains(x, y);
                RectF area = cropOnScreen();
                int margin = dp(25);
                RectF near = new RectF(area);
                near.inset(-margin, -margin);
                if (!near.contains(x, y)) return false;
                handle = 0;
                if (Math.abs(x - area.left) < margin) handle |= 1;
                else if (Math.abs(x - area.right) < margin) handle |= 2;
                if (Math.abs(y - area.top) < margin) handle |= 4;
                else if (Math.abs(y - area.bottom) < margin) handle |= 8;
                initialCrop.set(edit.crop);
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP ||
                    event.getActionMasked() == MotionEvent.ACTION_CANCEL) return true;
            if (event.getActionMasked() != MotionEvent.ACTION_MOVE) return true;
            if (!moved) {
                if (Math.hypot(x - sx, y - sy) < dp(3)) return true;
                checkpoint();
                moved = true;
            }
            if (tab == CAPTION) {
                edit.textX = PhotoEdit.clamp((x - shown.left) / shown.width(), 0, 1);
                edit.textY = PhotoEdit.clamp((y - shown.top) / shown.height(), 0, 1);
            } else {
                float dx = (x - sx) / shown.width(), dy = (y - sy) / shown.height();
                edit.crop.set(initialCrop);
                if (handle == 0) {
                    edit.crop.offset(PhotoEdit.clamp(dx, -edit.crop.left, 1 - edit.crop.right),
                            PhotoEdit.clamp(dy, -edit.crop.top, 1 - edit.crop.bottom));
                }
                if ((handle & 1) > 0) edit.crop.left = PhotoEdit.clamp(initialCrop.left + dx, 0, initialCrop.right - .06f);
                if ((handle & 2) > 0) edit.crop.right = PhotoEdit.clamp(initialCrop.right + dx, initialCrop.left + .06f, 1);
                if ((handle & 4) > 0) edit.crop.top = PhotoEdit.clamp(initialCrop.top + dy, 0, initialCrop.bottom - .06f);
                if ((handle & 8) > 0) edit.crop.bottom = PhotoEdit.clamp(initialCrop.bottom + dy, initialCrop.top + .06f, 1);
                TextView size = panel.findViewWithTag("cropSize");
                if (size != null) size.setText(cropDimensions());
            }
            invalidate();
            return true;
        }

        private boolean correctionTouch(MotionEvent event) {
            float x = event.getX(), y = event.getY();
            PaperCorrection corners = guideCorners();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    handle = -1;
                    float nearest = dp(36);
                    for (int i = 0; i < 4; i++) {
                        float distance = (float) Math.hypot(x - screenX(corners, i), y - screenY(corners, i));
                        if (distance < nearest) {
                            nearest = distance;
                            handle = i;
                        }
                    }
                    if (handle < 0) return false;
                    sx = fingerX = x;
                    sy = fingerY = y;
                    cornerStartX = corners.x(handle);
                    cornerStartY = corners.y(handle);
                    moved = false;
                    cornerDragging = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!cornerDragging || event.getPointerCount() != 1) return true;
                    fingerX = x;
                    fingerY = y;
                    if (moved || Math.hypot(x - sx, y - sy) >= dp(2)) {
                        PaperCorrection next = corners.move(handle, cornerStartX + (x - sx) / shown.width(),
                                cornerStartY + (y - sy) / shown.height());
                        if (corners != next) {
                            moved = true;
                            edit.correction = next;
                            edit.crop.set(0, 0, 1, 1);
                            if (beforeAuto != null) setAutoApplyEnabled();
                        }
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    cornerDragging = false;
                    break;
            }
            invalidate();
            return true;
        }

        private boolean circleTouch(MotionEvent event) {
            RectF crop = edit.photoRect(photo);
            float x = event.getX(), y = event.getY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    float centerY = shown.top + shown.width() / 2;
                    if (Math.hypot(x - shown.centerX(), y - centerY) > edit.circleRadius(crop) * displayScale) return false;
                    sx = x;
                    sy = y;
                    initialCircleX = edit.circleCenterX(crop);
                    initialCircleY = edit.circleCenterY(crop);
                    moved = false;
                    pinched = false;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (event.getPointerCount() == 2) startCirclePinch(event, crop);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (pinched) {
                        if (event.getPointerCount() == 2) moveCirclePinch(event, crop);
                        return true;
                    }
                    if (!moved) {
                        if (Math.hypot(x - sx, y - sy) < dp(3)) return true;
                        checkpoint();
                        moved = true;
                    }
                    float scale = displayScale * edit.circleScale();
                    positionCircle(crop, initialCircleX - (x - sx) / scale, initialCircleY - (y - sy) / scale);
                    invalidate();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (pinched) updatePanel();
                    pinched = false;
                    break;
            }
            return true;
        }

        private void startCirclePinch(MotionEvent event, RectF crop) {
            if (!moved) checkpoint();
            pinched = true;
            moved = true;
            pinchSpan = Math.max(1, pointerSpan(event));
            pinchZoom = edit.circleZoom;
            float scale = displayScale * edit.circleScale();
            pinchSourceX = edit.circleCenterX(crop) + (midpointX(event) - shown.centerX()) / scale;
            pinchSourceY = edit.circleCenterY(crop) + (midpointY(event) - shown.top - shown.width() / 2) / scale;
        }

        private void moveCirclePinch(MotionEvent event, RectF crop) {
            edit.circleZoom = Math.round(PhotoEdit.clamp(pinchZoom * pointerSpan(event) / pinchSpan,
                    PhotoEdit.MIN_CIRCLE_ZOOM, PhotoEdit.MAX_CIRCLE_ZOOM));
            float scale = displayScale * edit.circleScale();
            positionCircle(crop, pinchSourceX - (midpointX(event) - shown.centerX()) / scale,
                    pinchSourceY - (midpointY(event) - shown.top - shown.width() / 2) / scale);
            invalidate();
        }

        private float pointerSpan(MotionEvent event) {
            return (float) Math.hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1));
        }

        private float midpointX(MotionEvent event) { return (event.getX(0) + event.getX(1)) / 2; }
        private float midpointY(MotionEvent event) { return (event.getY(0) + event.getY(1)) / 2; }

        private void positionCircle(RectF crop, float x, float y) {
            float radius = edit.circleRadius(crop) / edit.circleScale();
            edit.circleX = (PhotoEdit.clamp(x, crop.left + radius, crop.right - radius) - crop.left) / crop.width();
            edit.circleY = (PhotoEdit.clamp(y, crop.top + radius, crop.bottom - radius) - crop.top) / crop.height();
        }

        private boolean brushTouch(MotionEvent event) {
            float x = event.getX(), y = event.getY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!shown.contains(x, y)) return false;
                    sx = x;
                    sy = y;
                    brush.reset();
                    brush.moveTo(x, y);
                    brush.lineTo(x + .08f, y);
                    brushing = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!brushing) return false;
                    for (int i = 0; i < event.getHistorySize(); i++) {
                        addBrushPoint(event.getHistoricalX(i), event.getHistoricalY(i));
                    }
                    addBrushPoint(x, y);
                    break;
                case MotionEvent.ACTION_UP:
                    if (!brushing) return false;
                    addBrushPoint(x, y);
                    float[] center = {sx, sy, sx + brushDiameter(), sy};
                    screenToSource.mapPoints(center);
                    float diameter = (float) Math.hypot(center[2] - center[0], center[3] - center[1]);
                    Path source = new Path();
                    brush.transform(screenToSource, source);
                    brushing = false;
                    repair(source, PhotoEdit.clamp(diameter, 2, Math.max(photo.getWidth(), photo.getHeight()) * .16f));
                    break;
                case MotionEvent.ACTION_CANCEL:
                    brushing = false;
                    break;
            }
            invalidate();
            return true;
        }

        private void addBrushPoint(float x, float y) {
            brush.lineTo(PhotoEdit.clamp(x, shown.left, shown.right), PhotoEdit.clamp(y, shown.top, shown.bottom));
        }
    }
}
