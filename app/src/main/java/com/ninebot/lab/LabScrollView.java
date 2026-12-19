package com.ninebot.lab;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.ScrollView;

/**
 * 内嵌在页面滚动里的列表框：手指按下时就把父级拦截关掉，
 * 否则外层 ScrollView 会先抢走竖向滑动，框里的内容就永远滑不动。
 *
 * <p>关键点是不能放在 OnTouchListener 里做——行是可点击的，
 * DOWN 会被行消费掉，ScrollView 的 onTouchEvent 根本不执行。</p>
 */
final class LabScrollView extends ScrollView {

    LabScrollView(Context context) {
        super(context);
        setVerticalScrollBarEnabled(true);
        setClipToPadding(false);
        setFillViewport(false);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            boolean scrollable = canScrollVertically(1) || canScrollVertically(-1);
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(scrollable);
            }
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
        }
        return super.onInterceptTouchEvent(event);
    }
}
