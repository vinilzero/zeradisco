package android.widget;
import android.graphics.Bitmap;
public class ImageView {
    private Object tag;
    public Object getTag() { return tag; }
    public void setTag(Object t) { tag = t; }
    public void setImageBitmap(Bitmap b) {}
    public boolean post(Runnable r) { r.run(); return true; }
}
