package br.com.primecell.registrodealbuns;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Serve, somente leitura, as imagens de conquista geradas em cacheDir/shared
 * para o compartilhamento (ACTION_SEND com content://, sem permissão extra).
 */
public class ShareProvider extends ContentProvider {

    private File fileFor(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains("\\")
                || !name.endsWith(".png"))
            throw new FileNotFoundException("arquivo inválido");
        try {
            File dir = new File(getContext().getCacheDir(), "shared");
            File f = new File(dir, name);
            if (!f.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator))
                throw new FileNotFoundException("fora da pasta compartilhada");
            if (!f.exists()) throw new FileNotFoundException("não existe");
            return f;
        } catch (FileNotFoundException e) {
            throw e;
        } catch (Exception e) {
            throw new FileNotFoundException("erro ao abrir");
        }
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("somente leitura");
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) { return "image/png"; }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        MatrixCursor cur = new MatrixCursor(
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        try {
            File f = fileFor(uri);
            cur.addRow(new Object[]{f.getName(), f.length()});
        } catch (Exception ignored) {}
        return cur;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("somente leitura");
    }

    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) {
        throw new UnsupportedOperationException("somente leitura");
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("somente leitura");
    }
}
