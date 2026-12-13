package ir.farawebyar.gapane.ui.components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import java.util.ArrayDeque;

/** Live microphone amplitude waveform used while recording a voice message. */
public class WaveformView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArrayDeque<Float> levels = new ArrayDeque<>();
    private int barColor = 0xff229ed9;
    private int maxBars = 56;

    public WaveformView(Context context) { super(context); init(); }
    public WaveformView(Context context, AttributeSet attrs) { super(context, attrs); init(); }
    private void init() { setMinimumHeight(38); }

    public void addAmplitude(int amplitude) {
        float normalized = Math.max(0.08f, Math.min(1f, amplitude / 32767f));
        levels.addLast(normalized);
        while (levels.size() > maxBars) levels.removeFirst();
        postInvalidate();
    }

    public void clear() { levels.clear(); postInvalidate(); }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        paint.setColor(barColor);
        paint.setStrokeWidth(3f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        int count = Math.max(1, levels.size());
        float gap = 3f;
        float barWidth = Math.max(2f, Math.min(4f, (w - gap * (count - 1)) / count));
        float total = count * barWidth + (count - 1) * gap;
        float x = Math.max(0, (w - total) / 2f);
        for (Float level : levels) {
            float barHeight = Math.max(4f, level * (h - 4f));
            float top = (h - barHeight) / 2f;
            canvas.drawRoundRect(new RectF(x, top, x + barWidth, top + barHeight), 3f, 3f, paint);
            x += barWidth + gap;
        }
    }
}
