package android.graphics;
public class BitmapFactory {
    public static class Options {
        public boolean inJustDecodeBounds = false;
        public int inSampleSize = 1;
        public int outWidth = 0;
        public int outHeight = 0;
    }
    public static Bitmap decodeFile(String path) { return new Bitmap(); }
    public static Bitmap decodeFile(String path, Options o) { return new Bitmap(); }
}
