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
import android.widget.TextView;

final class GalleryHome extends ViewGroup {
    static final int WALL_TOP = 0xffebd9c7;
    static final int WALL_BOTTOM = 0xfff2e5d5;
    private static final int TEXT = 0xff3a291a;
    private static final int WALL_AT_FADE = 0xfff0e0ce;

    private final TextView heading, copyright, privacy;
    private final Button open;
    private final Drawable photoIcon;
    private final Bitmap scene;
    private final Paint wall = new Paint(), gallery = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix sceneMatrix = new Matrix();
    private final BitmapShader galleryShader;
    private float scale, galleryBottom;

    GalleryHome(Context context, Bitmap scene, Typeface serif, Runnable pickPhoto, Runnable showPrivacy) {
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

        copyright = new TextView(context);
        copyright.setText(R.string.copyright_notice);
        copyright.setTextColor(TEXT);
        copyright.setTextSize(11);
        copyright.setAlpha(.5f);
        copyright.setGravity(Gravity.CENTER);
        addView(copyright);

        privacy = new TextView(context);
        privacy.setText(R.string.privacy_title);
        privacy.setTextColor(0xff69554a);
        privacy.setTextSize(11);
        privacy.setGravity(Gravity.CENTER);
        privacy.setOnClickListener(view -> showPrivacy.run());
        addView(privacy);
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

        copyright.measure(exact(width), exact(dp(27)));
        privacy.measure(exact(dp(104)), exact(dp(44)));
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
        center(copyright, footer - dp(14));
        center(privacy, Math.min(footer + dp(15), height - dp(22)));
    }

    private void center(View child, float y) {
        int width = child.getMeasuredWidth(), height = child.getMeasuredHeight();
        int left = (getWidth() - width) / 2, top = Math.round(y - height / 2f);
        child.layout(left, top, left + width, top + height);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private static int exact(int value) { return MeasureSpec.makeMeasureSpec(value, MeasureSpec.EXACTLY); }
}
