package com.dphonor.bydguard.watch;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * JVM 单测用最小 Context/SharedPreferences 替身（protocol 模块无 Robolectric 依赖）。
 * 只覆盖 WatchVehicleFetcher 唤醒节流用到的 getSharedPreferences(String, int) 与
 * long 读写；其余方法按用途抛 UnsupportedOperationException（用到即补）。
 */
public class FakeContext extends Context {

    private final Map<String, FakePrefs> prefsByFile = new HashMap<String, FakePrefs>();

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        synchronized (prefsByFile) {
            FakePrefs p = prefsByFile.get(name);
            if (p == null) {
                p = new FakePrefs();
                prefsByFile.put(name, p);
            }
            return p;
        }
    }

    @Override
    public boolean isDeviceProtectedStorage() {
        return false;
    }

    @Override
    public Context createDeviceProtectedStorageContext() {
        return this;
    }

    @Override
    public Context createDisplayContext(android.view.Display display) {
        return this;
    }

    @Override
    public Context createConfigurationContext(android.content.res.Configuration overrideConfig) {
        return this;
    }

    @Override
    public Context createContextForSplit(String splitName) {
        return this;
    }

    @Override
    public Context createPackageContext(String packageName, int flags) throws android.content.pm.PackageManager.NameNotFoundException {
        return this;
    }

    @Override
    public void enforceCallingOrSelfUriPermission(android.net.Uri uri, int mode, String message) {
    }

    @Override
    public void enforceUriPermission(android.net.Uri uri, String readPermission, String writePermission, int pid, int uid, int mode, String message) {
    }

    @Override
    public android.content.res.AssetManager getAssets() {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.content.res.Resources getResources() {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.content.pm.PackageManager getPackageManager() {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.content.ContentResolver getContentResolver() {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.os.Looper getMainLooper() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File getFilesDir() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File getExternalFilesDir(String type) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getPackageName() {
        return "com.dphonor.test";
    }

    @Override
    public String getOpPackageName() {
        return "com.dphonor.test";
    }

    @Override
    public android.content.Context getApplicationContext() {
        return this;
    }

    @Override
    public void startActivity(android.content.Intent intent) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void sendBroadcast(android.content.Intent intent) {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver receiver, android.content.IntentFilter filter) {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver receiver, android.content.IntentFilter filter, int flags) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void unregisterReceiver(android.content.BroadcastReceiver receiver) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void enforceCallingUriPermission(android.net.Uri uri, int mode, String message) {
    }

    @Override
    public void enforceUriPermission(android.net.Uri uri, int pid, int uid, int mode, String message) {
    }

    @Override
    public int checkUriPermission(android.net.Uri uri, String readPermission, String writePermission, int pid, int uid, int mode) {
        return 0;
    }

    @Override
    public int checkCallingOrSelfUriPermission(android.net.Uri uri, int mode) {
        return 0;
    }

    @Override
    public int checkCallingUriPermission(android.net.Uri uri, int mode) {
        return 0;
    }

    @Override
    public int checkUriPermission(android.net.Uri uri, int pid, int uid, int mode) {
        return 0;
    }

    @Override
    public void revokeUriPermission(String toPackage, android.net.Uri uri, int mode) {
    }

    @Override
    public void revokeUriPermission(android.net.Uri uri, int mode) {
    }

    @Override
    public void grantUriPermission(String toPackage, android.net.Uri uri, int mode) {
    }

    @Override
    public void enforceCallingOrSelfPermission(String permission, String message) {
    }

    @Override
    public void enforceCallingPermission(String permission, String message) {
    }

    @Override
    public void enforcePermission(String permission, int pid, int uid, String message) {
    }

    @Override
    public int checkSelfPermission(String permission) {
        return 0;
    }

    @Override
    public int checkCallingOrSelfPermission(String permission) {
        return 0;
    }

    @Override
    public int checkCallingPermission(String permission) {
        return 0;
    }

    @Override
    public int checkPermission(String permission, int pid, int uid) {
        return 0;
    }

    @Override
    public String getSystemServiceName(Class<?> serviceClass) {
        return null;
    }

    @Override
    public Object getSystemService(String name) {
        return null;
    }

    @Override
    public boolean startInstrumentation(android.content.ComponentName className, String profileFile, android.os.Bundle arguments) {
        return false;
    }

    @Override
    public void unbindService(android.content.ServiceConnection conn) {
    }

    @Override
    public boolean bindService(android.content.Intent service, android.content.ServiceConnection conn, int flags) {
        return false;
    }

    @Override
    public boolean stopService(android.content.Intent name) {
        return false;
    }

    @Override
    public android.content.ComponentName startForegroundService(android.content.Intent service) {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.content.ComponentName startService(android.content.Intent service) {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver receiver,
                                                   android.content.IntentFilter filter,
                                                   String broadcastPermission,
                                                   android.os.Handler scheduler) {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver receiver,
                                                   android.content.IntentFilter filter,
                                                   String broadcastPermission,
                                                   android.os.Handler scheduler,
                                                   int flags) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void removeStickyBroadcastAsUser(android.content.Intent intent, android.os.UserHandle user) {
    }

    @Override
    public void sendStickyOrderedBroadcastAsUser(android.content.Intent intent, android.os.UserHandle user,
                                                 android.content.BroadcastReceiver resultReceiver,
                                                 android.os.Handler scheduler, int initialCode,
                                                 String initialData, android.os.Bundle initialExtras) {
    }

    @Override
    public void sendStickyBroadcastAsUser(android.content.Intent intent, android.os.UserHandle user) {
    }

    @Override
    public void removeStickyBroadcast(android.content.Intent intent) {
    }

    @Override
    public void sendStickyOrderedBroadcast(android.content.Intent intent,
                                           android.content.BroadcastReceiver resultReceiver,
                                           android.os.Handler scheduler, int initialCode,
                                           String initialData, android.os.Bundle initialExtras) {
    }

    @Override
    public void sendStickyBroadcast(android.content.Intent intent) {
    }

    @Override
    public void sendOrderedBroadcastAsUser(android.content.Intent intent, android.os.UserHandle user,
                                           String receiverPermission,
                                           android.content.BroadcastReceiver resultReceiver,
                                           android.os.Handler scheduler, int initialCode,
                                           String initialData, android.os.Bundle initialExtras) {
    }

    @Override
    public void sendBroadcastAsUser(android.content.Intent intent, android.os.UserHandle user, String receiverPermission) {
    }

    @Override
    public void sendBroadcastAsUser(android.content.Intent intent, android.os.UserHandle user) {
    }

    @Override
    public void sendOrderedBroadcast(android.content.Intent intent, String receiverPermission,
                                     android.content.BroadcastReceiver resultReceiver,
                                     android.os.Handler scheduler, int initialCode,
                                     String initialData, android.os.Bundle initialExtras) {
    }

    @Override
    public void sendOrderedBroadcast(android.content.Intent intent, String receiverPermission) {
    }

    @Override
    public void sendBroadcast(android.content.Intent intent, String receiverPermission) {
    }

    @Override
    public void startIntentSender(android.content.IntentSender intent, android.content.Intent fillInIntent,
                                  int flagsMask, int flagsValues, int extraFlags, android.os.Bundle options) throws android.content.IntentSender.SendIntentException {
        throw new UnsupportedOperationException();
    }

    @Override
    public void startIntentSender(android.content.IntentSender intent, android.content.Intent fillInIntent,
                                  int flagsMask, int flagsValues, int extraFlags) throws android.content.IntentSender.SendIntentException {
        throw new UnsupportedOperationException();
    }

    @Override
    public void startActivities(android.content.Intent[] intents, android.os.Bundle options) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void startActivities(android.content.Intent[] intents) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void startActivity(android.content.Intent intent, android.os.Bundle options) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void clearWallpaper() {
    }

    @Override
    public void setWallpaper(java.io.InputStream input) throws java.io.IOException {
        throw new UnsupportedOperationException();
    }

    @Override
    public void setWallpaper(android.graphics.Bitmap bitmap) throws java.io.IOException {
        throw new UnsupportedOperationException();
    }

    @Override
    public int getWallpaperDesiredMinimumWidth() {
        return 0;
    }

    @Override
    public int getWallpaperDesiredMinimumHeight() {
        return 0;
    }

    @Override
    public android.graphics.drawable.Drawable peekWallpaper() {
        return null;
    }

    @Override
    public android.graphics.drawable.Drawable getWallpaper() {
        return null;
    }

    @Override
    public java.io.File getDatabasePath(String name) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String[] databaseList() {
        return new String[0];
    }

    @Override
    public boolean moveDatabaseFrom(Context sourceContext, String name) {
        return false;
    }

    @Override
    public boolean deleteDatabase(String name) {
        return false;
    }

    @Override
    public android.database.sqlite.SQLiteDatabase openOrCreateDatabase(String name, int mode,
                                                                       android.database.sqlite.SQLiteDatabase.CursorFactory factory) {
        throw new UnsupportedOperationException();
    }

    @Override
    public android.database.sqlite.SQLiteDatabase openOrCreateDatabase(String name, int mode,
                                                                       android.database.sqlite.SQLiteDatabase.CursorFactory factory,
                                                                       android.database.DatabaseErrorHandler errorHandler) {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File getDir(String name, int mode) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String[] fileList() {
        return new String[0];
    }

    @Override
    public boolean deleteFile(String name) {
        return false;
    }

    @Override
    public java.io.FileInputStream openFileInput(String name) throws java.io.FileNotFoundException {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.FileOutputStream openFileOutput(String name, int mode) throws java.io.FileNotFoundException {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File getCacheDir() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File getCodeCacheDir() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File getExternalCacheDir() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File[] getExternalCacheDirs() {
        return new java.io.File[0];
    }

    @Override
    public java.io.File[] getExternalFilesDirs(String type) {
        return new java.io.File[0];
    }

    @Override
    public java.io.File getObbDir() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File[] getObbDirs() {
        return new java.io.File[0];
    }

    @Override
    public java.io.File[] getExternalMediaDirs() {
        return new java.io.File[0];
    }

    @Override
    public java.io.File getNoBackupFilesDir() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File getDataDir() {
        throw new UnsupportedOperationException();
    }

    @Override
    public java.io.File getFileStreamPath(String name) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean deleteSharedPreferences(String name) {
        return false;
    }

    @Override
    public boolean moveSharedPreferencesFrom(Context sourceContext, String name) {
        return false;
    }

    @Override
    public String getPackageCodePath() {
        return "test";
    }

    @Override
    public String getPackageResourcePath() {
        return "test";
    }

    @Override
    public android.content.pm.ApplicationInfo getApplicationInfo() {
        throw new UnsupportedOperationException();
    }

    @Override
    public ClassLoader getClassLoader() {
        return FakeContext.class.getClassLoader();
    }

    @Override
    public android.content.res.Resources.Theme getTheme() {
        throw new UnsupportedOperationException();
    }

    @Override
    public void setTheme(int resid) {
        throw new UnsupportedOperationException();
    }

    /** 极简内存 SharedPreferences：commit/apply 即写，仅 long/字符串/清空被用到。 */
    public static class FakePrefs implements SharedPreferences {
        private final Map<String, Object> data = new HashMap<String, Object>();

        @Override
        public Map<String, ?> getAll() {
            return new HashMap<String, Object>(data);
        }

        @Override
        public String getString(String key, String defValue) {
            Object v = data.get(key);
            return v instanceof String ? (String) v : defValue;
        }

        @Override
        public Set<String> getStringSet(String key, Set<String> defValues) {
            return defValues;
        }

        @Override
        public int getInt(String key, int defValue) {
            Object v = data.get(key);
            return v instanceof Integer ? (Integer) v : defValue;
        }

        @Override
        public long getLong(String key, long defValue) {
            Object v = data.get(key);
            return v instanceof Long ? (Long) v : defValue;
        }

        @Override
        public float getFloat(String key, float defValue) {
            Object v = data.get(key);
            return v instanceof Float ? (Float) v : defValue;
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            Object v = data.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }

        @Override
        public boolean contains(String key) {
            return data.containsKey(key);
        }

        @Override
        public Editor edit() {
            return new Editor() {
                @Override
                public Editor putString(String key, String value) {
                    if (value == null) data.remove(key); else data.put(key, value);
                    return this;
                }

                @Override
                public Editor putStringSet(String key, Set<String> values) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Editor putInt(String key, int value) {
                    data.put(key, value);
                    return this;
                }

                @Override
                public Editor putLong(String key, long value) {
                    data.put(key, value);
                    return this;
                }

                @Override
                public Editor putFloat(String key, float value) {
                    data.put(key, value);
                    return this;
                }

                @Override
                public Editor putBoolean(String key, boolean value) {
                    data.put(key, value);
                    return this;
                }

                @Override
                public Editor remove(String key) {
                    data.remove(key);
                    return this;
                }

                @Override
                public Editor clear() {
                    data.clear();
                    return this;
                }

                @Override
                public boolean commit() {
                    return true;
                }

                @Override
                public void apply() {
                    // 内存实现：apply 立即生效（测试确定性）。
                }
            };
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        }
    }
}
