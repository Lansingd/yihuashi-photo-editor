package com.yihuashi.pic;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class GalleryHome extends ViewGroup {
    static final int WALL_TOP = 0xffebd9c7;
    static final int WALL_BOTTOM = 0xfff2e5d5;
    private static final int TEXT = 0xff3a291a;
    private static final int WALL_AT_FADE = 0xfff0e0ce;

    private final TextView heading, publisher, version, update;
    private final LinearLayout footerLinks;
    private final Button open;
    private final Drawable photoIcon;
    private final Bitmap scene;
    private final Paint wall = new Paint(), gallery = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix sceneMatrix = new Matrix();
    private final BitmapShader galleryShader;
    private float scale, galleryBottom;

    GalleryHome(Context context, Bitmap scene, Typeface serif, String versionName,
            Runnable pickPhoto, Runnable showPrivacy, Runnable showVersion, Runnable showDiagnostics) {
        super(context);
        this.scene = scene;
        setWillNotDraw(false);
        galleryShader = scene == null ? null : new BitmapShader(scene, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        heading = new TextView(context);
        heading.setText(R.string.app_name);
        heading.setTextColor(TEXT);
        heading.setTypeface(serif);
        heading.setFontVariationSettings("'wght' 680");
        heading.setLetterSpacing(.08f);
        heading.setSingleLine();
        heading.setIncludeFontPadding(false);
        heading.setGravity(Gravity.CENTER);
        heading.setAccessibilityHeading(true);
        addView(heading);

        open = new Button(context);
        open.setText("打开照片");
        open.setTextColor(0xff392408);
        open.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        open.setLetterSpacing(.045f);
        open.setAllCaps(false);
        open.setSingleLine();
        open.setGravity(Gravity.CENTER);
        open.setStateListAnimator(null);
        open.setElevation(dp(8));
        open.setOutlineSpotShadowColor(0xff8e5b21);
        GradientDrawable gold = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xffffe3a0, 0xffeac16a, 0xffca942f});
        gold.setCornerRadius(dp(48));
        gold.setStroke(dp(1), 0xffd7a64e);
        open.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2b633900), gold, null));
        photoIcon = context.getDrawable(R.drawable.ic_open_photo);
        open.setOnClickListener(view -> pickPhoto.run());
        addView(open);

        publisher = new TextView(context);
        publisher.setText(R.string.publisher_notice);
        publisher.setTextColor(TEXT);
        publisher.setTextSize(11);
        publisher.setAlpha(.5f);
        publisher.setGravity(Gravity.CENTER);
        publisher.setPadding(dp(12), 0, dp(12), 0);
        addView(publisher);

        footerLinks = new LinearLayout(context);
        TextView privacy = link(getResources().getString(R.string.privacy_title), showPrivacy);
        version = link("v" + versionName, showVersion);
        version.setOnLongClickListener(view -> {
            showDiagnostics.run();
            return true;
        });
        footerLinks.addView(privacy, new LinearLayout.LayoutParams(0, -1, 1));
        footerLinks.addView(version, new LinearLayout.LayoutParams(0, -1, 1));
        addView(footerLinks);

        update = link("", showVersion);
        update.setTextColor(0xff704510);
        update.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        update.setVisibility(GONE);
        addView(update);
    }

    private TextView link(String text, Runnable action) {
        TextView link = new TextView(getContext());
        link.setText(text);
        link.setTextColor(0xff69554a);
        link.setTextSize(11);
        link.setGravity(Gravity.CENTER);
        link.setOnClickListener(view -> action.run());
        return link;
    }

    void showUpdate(String text) {
        update.setText(text);
        update.setVisibility(text.isEmpty() ? GONE : VISIBLE);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(width, height);
        scale = Math.min(width / 941f, height / 1570f);

        heading.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(79 * scale, dp(52)));
        heading.measure(exact(width), MeasureSpec.UNSPECIFIED);

        int actionWidth = Math.min(Math.round(width * .82f), Math.round(Math.max(dp(208), 612 * scale)));
        int actionHeight = Math.max(dp(48), Math.round(122 * scale));
        open.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(dp(15), 41 * scale));
        int iconSize = Math.round(Math.max(dp(20), 50 * scale));
        photoIcon.setBounds(0, 0, iconSize, iconSize);
        open.setCompoundDrawablesRelative(photoIcon, null, null, null);
        open.setCompoundDrawablePadding(dp(10));
        int openTextWidth = Math.round(open.getPaint().measureText(open.getText().toString())) + dp(5);
        int sidePadding = Math.max(dp(12), (actionWidth - iconSize - dp(10) - openTextWidth) / 2);
        open.setPaddingRelative(sidePadding, 0, sidePadding, 0);
        open.measure(exact(actionWidth), exact(actionHeight));

        publisher.measure(exact(width), MeasureSpec.UNSPECIFIED);
        footerLinks.measure(exact(Math.min(width, dp(184))), exact(dp(44)));
        update.measure(exact(Math.min(width, dp(260))), exact(dp(44)));
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        if (width == 0 || height == 0) return;
        wall.setShader(new LinearGradient(0, 0, 0, height,
                new int[]{WALL_TOP, WALL_AT_FADE, 0xfff8ebd9, WALL_BOTTOM},
                new float[]{0, .53f, .68f, 1}, Shader.TileMode.CLAMP));
        if (galleryShader == null) return;
        float left = (width - scene.getWidth() * scale) / 2;
        float top = height * .128f - 214 * scale;
        galleryBottom = top + scene.getHeight() * scale;
        sceneMatrix.setScale(scale, scale);
        sceneMatrix.postTranslate(left, top);
        galleryShader.setLocalMatrix(sceneMatrix);
        LinearGradient fade = new LinearGradient(0, galleryBottom - 66 * scale, 0, galleryBottom,
                Color.WHITE, 0x00ffffff, Shader.TileMode.CLAMP);
        gallery.setShader(new ComposeShader(galleryShader, fade, PorterDuff.Mode.DST_IN));
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawRect(0, 0, getWidth(), getHeight(), wall);
        if (galleryShader == null) return;
        // Blend the gallery photo into the wall behind the controls.
        canvas.drawRect(0, 0, getWidth(), galleryBottom, gallery);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int height = bottom - top;
        center(heading, .58f * height);
        center(open, .757f * height);
        int footer = Math.max(Math.round(.92f * height), height - dp(75));
        center(publisher, footer - dp(14) - Math.max(0, publisher.getMeasuredHeight() - dp(27)) / 2f);
        center(footerLinks, Math.min(footer + dp(15), height - dp(22)));
        if (update.getVisibility() == VISIBLE) {
            center(update, Math.min(.85f * height, footer - dp(30) - publisher.getMeasuredHeight() / 2f));
        }
    }

    private void center(View child, float y) {
        int width = child.getMeasuredWidth(), height = child.getMeasuredHeight();
        int left = (getWidth() - width) / 2, top = Math.round(y - height / 2f);
        child.layout(left, top, left + width, top + height);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private static int exact(int value) { return MeasureSpec.makeMeasureSpec(value, MeasureSpec.EXACTLY); }
}
