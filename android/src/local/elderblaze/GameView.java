package local.elderblaze;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import local.elderblaze.core.Game;
import local.elderblaze.core.Platform;

/**
 * Draws the game scaled to fit the screen, passes touches to it, and plays
 * its music. This is the only Android-specific part of the game.
 */
public final class GameView extends View implements Platform, SoundPool.OnLoadCompleteListener {
    private static final String TAG = "ElderBlaze";
    /** Widest game area, in game units, however wide the screen is. */
    private static final int MAX_VIEW_WIDTH = 1100;

    private final Activity activity;
    private final Map<String, Bitmap> bitmaps = new HashMap<>();
    private final Paint imagePaint = new Paint();
    private final Paint fillPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect(), dst = new Rect();

    private Game game;
    private Canvas canvas;
    private float scale = 1f, offsetX, offsetY;
    private long lastFrame;
    private boolean running;
    private MediaPlayer player;
    private String musicPath;

    public GameView(Activity activity) {
        super(activity);
        this.activity = activity;
        imagePaint.setFilterBitmap(false);
        setFocusable(true);
        pool.setOnLoadCompleteListener(this);
        game = new Game(this);
    }

    // ----- frame loop -----

    void resume() {
        running = true;
        lastFrame = 0;
        if (player != null) player.start();
        invalidate();
    }

    void pause() {
        running = false;
        game.save();
        if (player != null && player.isPlaying()) player.pause();
    }

    void release() {
        stopMusic();
        pool.release();
        for (Bitmap b : bitmaps.values()) b.recycle();
        bitmaps.clear();
    }

    @Override protected void onDraw(Canvas c) {
        long now = System.nanoTime();
        int ms = lastFrame == 0 ? 0 : (int) Math.min(100, (now - lastFrame) / 1_000_000);
        lastFrame = now;
        game.tick(ms);

        // The game is always 432 units tall. On a screen wider than the
        // original 640x432 it gets wider instead of leaving bars at the sides.
        int viewW = Math.round(Game.H * getWidth() / (float) Math.max(1, getHeight()));
        viewW = Math.max(Game.W, Math.min(MAX_VIEW_WIDTH, viewW));
        game.setViewWidth(viewW);
        scale = Math.min(getWidth() / (float) viewW, getHeight() / (float) Game.H);
        offsetX = (getWidth() - viewW * scale) / 2f;
        offsetY = (getHeight() - Game.H * scale) / 2f;

        c.drawColor(0xFF000000);
        c.save();
        c.translate(offsetX, offsetY);
        c.scale(scale, scale);
        c.clipRect(0, 0, viewW, Game.H);
        canvas = c;
        game.render();
        canvas = null;
        c.restore();

        if (running) postInvalidateOnAnimation();
    }

    private int atX(MotionEvent e, int i) { return (int) ((e.getX(i) - offsetX) / scale); }
    private int atY(MotionEvent e, int i) { return (int) ((e.getY(i) - offsetY) / scale); }

    @Override public boolean onTouchEvent(MotionEvent e) {
        // every finger goes by its own number: one thumb steers while the other presses, and either may lift first
        int i = e.getActionIndex(), id = e.getPointerId(i), x = atX(e, i), y = atY(e, i);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (x >= 0 && y >= 0 && x < game.viewWidth() && y < Game.H) game.fingerDown(id, x, y, true);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                // on nothing of its own a second finger is the original's right button: use the held item toward that spot
                game.fingerDown(id, x, y, false);
                break;
            case MotionEvent.ACTION_MOVE:
                for (int k = 0; k < e.getPointerCount(); k++) game.fingerMove(e.getPointerId(k), atX(e, k), atY(e, k));
                break;
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_UP:
                game.fingerUp(id);
                break;
            case MotionEvent.ACTION_CANCEL:
                game.fingersGone();
                break;
            default:
                break;
        }
        return true;
    }

    /** Arrow keys and the number pad move the hero, as in the original. */
    private static int keyDirection(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_NUMPAD_8: return 0;
            case KeyEvent.KEYCODE_NUMPAD_9: return 1;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_NUMPAD_6: return 2;
            case KeyEvent.KEYCODE_NUMPAD_3: return 3;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_NUMPAD_2: return 4;
            case KeyEvent.KEYCODE_NUMPAD_1: return 5;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_NUMPAD_4: return 6;
            case KeyEvent.KEYCODE_NUMPAD_7: return 7;
            default: return -1;
        }
    }

    private int heldKey;

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        int dir = keyDirection(keyCode);
        if (keyCode == KeyEvent.KEYCODE_S || keyCode == KeyEvent.KEYCODE_NUMPAD_5) {
            // Search, on the keys the original has for it (0x4158e5)
            game.searchKey();
            return true;
        }
        if (dir < 0) return super.onKeyDown(keyCode, event);
        heldKey = keyCode;
        game.setPad(dir);
        return true;
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyDirection(keyCode) < 0) return super.onKeyUp(keyCode, event);
        if (keyCode == heldKey) game.setPad(-1);
        return true;
    }

    // ----- Platform -----

    private Bitmap bitmap(String name) {
        Bitmap b = bitmaps.get(name);
        if (b == null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            try (InputStream in = activity.getAssets().open("img/" + name + ".png")) {
                b = BitmapFactory.decodeStream(in, null, o);
            } catch (Exception ex) {
                Log.e(TAG, "cannot load image " + name, ex);
            }
            if (b == null) b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            bitmaps.put(name, b);
        }
        return b;
    }

    @Override public void drawImage(String name, int sx, int sy, int sw, int sh, int dx, int dy, int dw, int dh) {
        if (canvas == null) return;
        src.set(sx, sy, sx + sw, sy + sh);
        dst.set(dx, dy, dx + dw, dy + dh);
        // the Chinese lettering is drawn larger than the game's pixels, so it is smoothed; the art stays crisp
        boolean smooth = name.equals("labels_zh") || name.startsWith("stick_");
        if (smooth) imagePaint.setFilterBitmap(true);
        canvas.drawBitmap(bitmap(name), src, dst, imagePaint);
        if (smooth) imagePaint.setFilterBitmap(false);
    }

    private final android.graphics.ColorFilter[] shades = new android.graphics.ColorFilter[GHOST + 1];

    @Override public void setShade(int level) {
        int l = level == GHOST ? GHOST : Math.max(0, Math.min(15, level));
        if (l == GHOST && shades[l] == null) {
            shades[l] = new android.graphics.ColorMatrixColorFilter(new float[]{
                    0, 0, 0, 0, GHOST_GREY, 0, 0, 0, 0, GHOST_GREY, 0, 0, 0, 0, GHOST_GREY, 0, 0, 0, 0.5f, 0});
        }
        if (l == 1) {
            imagePaint.setColorFilter(null);
            return;
        }
        if (shades[l] == null) {
            // the shade tables (0x444010) move a colour down its 16-step ramp by level - 1 steps (level 0 one up)
            float k = SHADE_SCALE[l], o = SHADE_OFFSET[l];
            shades[l] = new android.graphics.ColorMatrixColorFilter(new float[]{
                    k, 0, 0, 0, o, 0, k, 0, 0, o, 0, 0, k, 0, o, 0, 0, 0, 1, 0});
        }
        imagePaint.setColorFilter(shades[l]);
    }

    @Override public void clip(int x, int y, int w, int h) {
        if (canvas == null) return;
        canvas.save();
        canvas.clipRect(x, y, x + w, y + h);
    }

    @Override public void unclip() {
        if (canvas != null) canvas.restore();
    }

    @Override public void fillRect(int x, int y, int w, int h, int argb) {
        if (canvas == null) return;
        fillPaint.setColor(argb);
        canvas.drawRect(x, y, x + w, y + h, fillPaint);
    }

    @Override public void drawText(String text, int x, int y, int size, int argb) {
        if (canvas == null) return;
        textPaint.setTextSize(size);
        textPaint.setColor(argb);
        canvas.drawText(text, x, y, textPaint);
    }

    @Override public int textWidth(String text, int size) {
        textPaint.setTextSize(size);
        return (int) Math.ceil(textPaint.measureText(text));
    }

    @Override public List<String> readLines(String assetPath) {
        List<String> lines = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                activity.getAssets().open(assetPath), StandardCharsets.UTF_8))) {
            for (String line = r.readLine(); line != null; line = r.readLine()) lines.add(line);
        } catch (Exception ex) {
            throw new RuntimeException("cannot read asset " + assetPath, ex);
        }
        return lines;
    }

    @Override public boolean hasAsset(String assetPath) {
        try (AssetFileDescriptor fd = activity.getAssets().openFd(assetPath)) {
            return fd != null;
        } catch (Exception ex) {
            return false;
        }
    }

    @Override public boolean playMusic(String assetPath) {
        if (assetPath != null && assetPath.equals(musicPath)) return true;
        stopMusic();
        musicPath = assetPath;
        if (assetPath == null) return true;
        // A music problem must never stop the game from running.
        try (AssetFileDescriptor fd = activity.getAssets().openFd(assetPath)) {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            mp.setLooping(true);
            mp.prepare();
            mp.start();
            player = mp;
            return true;
        } catch (Exception ex) {
            Log.w(TAG, "cannot play " + assetPath, ex);
            musicPath = null;
            return false;
        }
    }

    private void stopMusic() {
        if (player != null) {
            try {
                player.stop();
            } catch (IllegalStateException ignored) {
                // already stopped
            }
            player.release();
            player = null;
        }
        musicPath = null;
    }

    // Sound effects are loaded the first time each is asked for. Loading is
    // asynchronous, so the very first play of a sound waits for its load.
    private final SoundPool pool = new SoundPool.Builder().setMaxStreams(6)
            .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build();
    private final Map<String, Integer> soundIds = new HashMap<>();
    private final Map<Integer, Boolean> soundReady = new HashMap<>();
    private int playWhenLoaded;

    @Override public void onLoadComplete(SoundPool soundPool, int id, int status) {
        if (status != 0) return;
        soundReady.put(id, true);
        if (id == playWhenLoaded) {
            playWhenLoaded = 0;
            soundPool.play(id, soundVolume, soundVolume, 1, 0, 1f);
        }
    }

    @Override public void playSound(String name) {
        Integer id = soundIds.get(name);
        if (id == null) {
            // A sound problem must never stop the game from running.
            try (AssetFileDescriptor fd = activity.getAssets().openFd("audio/se/" + name + ".wav")) {
                id = pool.load(fd, 1);
                soundIds.put(name, id);
                playWhenLoaded = id;
            } catch (Exception ex) {
                Log.w(TAG, "cannot load sound " + name, ex);
            }
            return;
        }
        if (soundReady.containsKey(id)) pool.play(id, soundVolume, soundVolume, 1, 0, 1f);
        else playWhenLoaded = id;
    }

    @Override public void store(String key, String data) {
        android.content.SharedPreferences.Editor e = activity.getSharedPreferences("save", 0).edit();
        if (data == null) e.remove(key);
        else e.putString(key, data);
        e.apply();
    }

    @Override public String fetch(String key) {
        return activity.getSharedPreferences("save", 0).getString(key, null);
    }

    @Override public void askText(String title, String initial, int maxLength) {
        final android.widget.EditText edit = new android.widget.EditText(activity);
        edit.setSingleLine(true);
        edit.setText(initial);
        edit.setSelectAllOnFocus(true);
        edit.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(maxLength)});
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(edit)
                .setPositiveButton(android.R.string.ok, new TextAnswer(edit, game))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        edit.requestFocus();
    }

    /** Hands the typed name to the game when OK is pressed (static: this build's d8 cannot take inner classes). */
    private static final class TextAnswer implements android.content.DialogInterface.OnClickListener {
        private final android.widget.EditText edit;
        private final Game game;

        TextAnswer(android.widget.EditText edit, Game game) {
            this.edit = edit;
            this.game = game;
        }

        @Override public void onClick(android.content.DialogInterface d, int which) {
            game.textEntered(edit.getText().toString());
        }
    }

    private float soundVolume = 1f;

    @Override public void setSoundVolume(float volume) { soundVolume = Math.max(0f, Math.min(1f, volume)); }

    @Override public void unloadImage(String name) {
        Bitmap b = bitmaps.remove(name);
        if (b != null) b.recycle();
    }

    @Override public void quit() {
        activity.finish();
    }
}
