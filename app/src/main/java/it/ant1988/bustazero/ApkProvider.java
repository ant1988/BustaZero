package it.ant1988.bustazero;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
public class ApkProvider extends ContentProvider {
  public static final String AUTHORITY = "it.ant1988.bustazero.apkprovider";
  public static final String FILE_NAME = "update.apk";
  private File apkFile() { return new File(getContext().getCacheDir(), FILE_NAME); }
  public boolean onCreate() { return true; }
  public String getType(Uri uri) { return ("/" + FILE_NAME).equals(uri.getPath()) ? "application/vnd.android.package-archive" : null; }
  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    if (!("/" + FILE_NAME).equals(uri.getPath()) || !"r".equals(mode)) throw new FileNotFoundException("Invalid URI");
    File f = apkFile();
    if (!f.isFile()) throw new FileNotFoundException("Missing APK");
    return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
  }
  public Cursor query(Uri uri, String[] proj, String sel, String[] selArgs, String sort) {
    if (!("/" + FILE_NAME).equals(uri.getPath())) return null;
    File f = apkFile();
    String[] cols = (proj != null && proj.length > 0) ? proj : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
    MatrixCursor mc = new MatrixCursor(cols, 1);
    Object[] row = new Object[cols.length];
    for (int i = 0; i < cols.length; i++) {
      if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = "BustaZero-update.apk";
      else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
    }
    mc.addRow(row);
    return mc;
  }
  public Uri insert(Uri uri, ContentValues cv) { throw new UnsupportedOperationException(); }
  public int delete(Uri uri, String s, String[] sa) { throw new UnsupportedOperationException(); }
  public int update(Uri uri, ContentValues cv, String s, String[] sa) { throw new UnsupportedOperationException(); }
}
