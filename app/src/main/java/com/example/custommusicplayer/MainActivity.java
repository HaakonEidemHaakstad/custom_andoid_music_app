package com.example.custommusicplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public class MainActivity extends Activity {
    private static final int REQUEST_ADD_TRACKS = 100;
    private static final String PREFS_NAME = "music_player";
    private static final String KEY_PLAYLISTS = "playlists";
    private static final String KEY_SELECTED_PLAYLIST = "selected_playlist";
    private static final String KEY_REPEAT_MODE = "repeat_mode";
    private static final String KEY_SHUFFLE = "shuffle";

    private final ArrayList<Playlist> playlists = new ArrayList<>();
    private final Handler progressHandler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    private ArrayAdapter<String> playlistAdapter;
    private ArrayAdapter<String> trackAdapter;
    private Spinner playlistSpinner;
    private ListView trackListView;
    private TextView nowPlayingView;
    private TextView statusView;
    private TextView elapsedView;
    private TextView durationView;
    private SeekBar seekBar;
    private Button playPauseButton;
    private Button previousButton;
    private Button nextButton;
    private Button shuffleButton;
    private Button repeatButton;
    private Button deletePlaylistButton;
    private Button addTracksButton;

    private MediaPlayer mediaPlayer;
    private boolean playerPrepared;
    private boolean userSeeking;
    private boolean shuffleEnabled;
    private boolean updatingPlaylistSpinner;
    private RepeatMode repeatMode = RepeatMode.OFF;
    private int selectedPlaylistIndex;
    private int currentTrackIndex = -1;

    private final Runnable progressUpdater = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            progressHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadState();
        buildLayout();
        refreshPlaylistSpinner();
        refreshTrackList();
        updatePlaybackUi();
        progressHandler.post(progressUpdater);
    }

    @Override
    protected void onDestroy() {
        progressHandler.removeCallbacks(progressUpdater);
        releaseMediaPlayer(false);
        saveState();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_ADD_TRACKS || resultCode != RESULT_OK || data == null) {
            return;
        }

        Playlist playlist = currentPlaylist();
        if (playlist == null) {
            return;
        }

        int added = 0;
        ClipData clipData = data.getClipData();
        if (clipData != null) {
            for (int i = 0; i < clipData.getItemCount(); i++) {
                if (addTrackFromUri(playlist, clipData.getItemAt(i).getUri(), data.getFlags())) {
                    added++;
                }
            }
        } else if (data.getData() != null) {
            if (addTrackFromUri(playlist, data.getData(), data.getFlags())) {
                added++;
            }
        }

        if (added > 0) {
            statusView.setText("Added " + added + " track" + (added == 1 ? "" : "s") + ".");
            saveState();
            refreshTrackList();
            updatePlaybackUi();
        } else {
            statusView.setText("No new tracks were added.");
        }
    }

    private void buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));
        root.setBackgroundColor(getColor(R.color.surface));
        setContentView(root);

        TextView titleView = new TextView(this);
        titleView.setText(getString(R.string.app_name));
        titleView.setTextColor(getColor(R.color.ink));
        titleView.setTextSize(28);
        titleView.setGravity(Gravity.START);
        root.addView(titleView, matchWrapParams());

        LinearLayout playlistRow = horizontalRow();
        root.addView(playlistRow, matchWrapParamsWithTopMargin(12));

        playlistAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new ArrayList<String>());
        playlistAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        playlistSpinner = new Spinner(this);
        playlistSpinner.setAdapter(playlistAdapter);
        playlistRow.addView(playlistSpinner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button addPlaylistButton = button("New");
        playlistRow.addView(addPlaylistButton, wrapButtonParams());

        deletePlaylistButton = button("Delete");
        playlistRow.addView(deletePlaylistButton, wrapButtonParams());

        addTracksButton = button("Add MP3s");
        root.addView(addTracksButton, matchWrapParamsWithTopMargin(10));

        nowPlayingView = label("Nothing playing", 18, R.color.ink);
        nowPlayingView.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(nowPlayingView, matchWrapParamsWithTopMargin(14));

        seekBar = new SeekBar(this);
        root.addView(seekBar, matchWrapParamsWithTopMargin(8));

        LinearLayout timeRow = horizontalRow();
        root.addView(timeRow, matchWrapParams());
        elapsedView = label("0:00", 13, R.color.muted_ink);
        durationView = label("0:00", 13, R.color.muted_ink);
        durationView.setGravity(Gravity.END);
        timeRow.addView(elapsedView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        timeRow.addView(durationView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout transportRow = horizontalRow();
        transportRow.setGravity(Gravity.CENTER);
        root.addView(transportRow, matchWrapParamsWithTopMargin(8));
        previousButton = button("Prev");
        playPauseButton = button("Play");
        nextButton = button("Next");
        transportRow.addView(previousButton, equalButtonParams());
        transportRow.addView(playPauseButton, equalButtonParams());
        transportRow.addView(nextButton, equalButtonParams());

        LinearLayout modeRow = horizontalRow();
        modeRow.setGravity(Gravity.CENTER);
        root.addView(modeRow, matchWrapParamsWithTopMargin(8));
        shuffleButton = button("Shuffle Off");
        repeatButton = button("Repeat Off");
        modeRow.addView(shuffleButton, equalButtonParams());
        modeRow.addView(repeatButton, equalButtonParams());

        statusView = label("", 14, R.color.muted_ink);
        statusView.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(statusView, matchWrapParamsWithTopMargin(8));

        trackAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_activated_1, new ArrayList<String>());
        trackListView = new ListView(this);
        trackListView.setAdapter(trackAdapter);
        trackListView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        trackListView.setBackgroundColor(getColor(R.color.surface_alt));
        root.addView(trackListView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
        ));

        bindInteractions(addPlaylistButton);
    }

    private void bindInteractions(Button addPlaylistButton) {
        playlistSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (updatingPlaylistSpinner || position == selectedPlaylistIndex) {
                    return;
                }
                releaseMediaPlayer(true);
                selectedPlaylistIndex = position;
                saveState();
                refreshTrackList();
                updatePlaybackUi();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        addPlaylistButton.setOnClickListener(view -> showAddPlaylistDialog());
        deletePlaylistButton.setOnClickListener(view -> confirmDeletePlaylist());
        addTracksButton.setOnClickListener(view -> openAudioPicker());
        playPauseButton.setOnClickListener(view -> togglePlayPause());
        previousButton.setOnClickListener(view -> playPrevious());
        nextButton.setOnClickListener(view -> playNext(true));
        shuffleButton.setOnClickListener(view -> {
            shuffleEnabled = !shuffleEnabled;
            saveState();
            updatePlaybackUi();
        });
        repeatButton.setOnClickListener(view -> {
            repeatMode = repeatMode.next();
            saveState();
            updatePlaybackUi();
        });

        trackListView.setOnItemClickListener((parent, view, position, id) -> playTrack(position));
        trackListView.setOnItemLongClickListener((parent, view, position, id) -> {
            confirmRemoveTrack(position);
            return true;
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    elapsedView.setText(formatTime(progress));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (mediaPlayer != null && playerPrepared) {
                    mediaPlayer.seekTo(seekBar.getProgress());
                }
                userSeeking = false;
            }
        });
    }

    private void showAddPlaylistDialog() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Playlist name");

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("New Playlist")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", null)
                .create();

        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) {
                    input.setError("Required");
                    return;
                }
                if (playlistNameExists(name)) {
                    input.setError("Name already exists");
                    return;
                }
                playlists.add(new Playlist(name));
                selectedPlaylistIndex = playlists.size() - 1;
                saveState();
                refreshPlaylistSpinner();
                refreshTrackList();
                updatePlaybackUi();
                dialog.dismiss();
            });
        });

        dialog.show();
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
    }

    private void confirmDeletePlaylist() {
        if (playlists.size() <= 1) {
            return;
        }

        Playlist playlist = currentPlaylist();
        if (playlist == null) {
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Delete Playlist")
                .setMessage("Delete \"" + playlist.name + "\"?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    releaseMediaPlayer(true);
                    playlists.remove(selectedPlaylistIndex);
                    selectedPlaylistIndex = Math.max(0, selectedPlaylistIndex - 1);
                    saveState();
                    refreshPlaylistSpinner();
                    refreshTrackList();
                    updatePlaybackUi();
                })
                .show();
    }

    private void confirmRemoveTrack(int position) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || position < 0 || position >= playlist.tracks.size()) {
            return;
        }

        Track track = playlist.tracks.get(position);
        new AlertDialog.Builder(this)
                .setTitle("Remove Track")
                .setMessage("Remove \"" + track.title + "\" from this playlist?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dialog, which) -> {
                    playlist.tracks.remove(position);
                    if (position == currentTrackIndex) {
                        releaseMediaPlayer(true);
                    } else if (position < currentTrackIndex) {
                        currentTrackIndex--;
                    }
                    saveState();
                    refreshTrackList();
                    updatePlaybackUi();
                })
                .show();
    }

    private void openAudioPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "audio/mpeg",
                "audio/mp3",
                "audio/x-mpeg"
        });

        try {
            startActivityForResult(intent, REQUEST_ADD_TRACKS);
        } catch (ActivityNotFoundException ex) {
            Toast.makeText(this, "No file picker is available.", Toast.LENGTH_LONG).show();
        }
    }

    private boolean addTrackFromUri(Playlist playlist, Uri uri, int flags) {
        if (uri == null || containsTrack(playlist, uri.toString())) {
            return false;
        }

        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
                return false;
            }
        }

        playlist.tracks.add(new Track(resolveDisplayName(uri), uri.toString()));
        return true;
    }

    private void togglePlayPause() {
        Playlist playlist = currentPlaylist();
        if (playlist == null || playlist.tracks.isEmpty()) {
            return;
        }

        if (mediaPlayer == null) {
            playTrack(currentTrackIndex >= 0 ? currentTrackIndex : 0);
            return;
        }

        if (!playerPrepared) {
            return;
        }

        if (mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
        } else {
            mediaPlayer.start();
        }
        updatePlaybackUi();
    }

    private void playTrack(int index) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || index < 0 || index >= playlist.tracks.size()) {
            return;
        }

        Track track = playlist.tracks.get(index);
        releaseMediaPlayer(false);
        currentTrackIndex = index;
        playerPrepared = false;
        seekBarSafeSet(0, 0);
        statusView.setText("Loading...");
        refreshTrackList();
        updatePlaybackUi();

        MediaPlayer nextPlayer = new MediaPlayer();
        nextPlayer.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        nextPlayer.setOnPreparedListener(mp -> {
            playerPrepared = true;
            seekBar.setMax(mp.getDuration());
            durationView.setText(formatTime(mp.getDuration()));
            mp.start();
            statusView.setText("");
            updatePlaybackUi();
        });
        nextPlayer.setOnCompletionListener(mp -> handleTrackCompleted());
        nextPlayer.setOnErrorListener((mp, what, extra) -> {
            statusView.setText("Could not play this track.");
            releaseMediaPlayer(true);
            refreshTrackList();
            updatePlaybackUi();
            return true;
        });

        try {
            nextPlayer.setDataSource(this, Uri.parse(track.uri));
            mediaPlayer = nextPlayer;
            nextPlayer.prepareAsync();
        } catch (IOException | RuntimeException ex) {
            nextPlayer.release();
            releaseMediaPlayer(true);
            statusView.setText("Could not open this track.");
            refreshTrackList();
            updatePlaybackUi();
        }
    }

    private void playPrevious() {
        Playlist playlist = currentPlaylist();
        if (playlist == null || playlist.tracks.isEmpty()) {
            return;
        }

        if (mediaPlayer != null && playerPrepared && mediaPlayer.getCurrentPosition() > 3000) {
            mediaPlayer.seekTo(0);
            return;
        }

        int previousIndex;
        if (shuffleEnabled && playlist.tracks.size() > 1) {
            previousIndex = randomTrackIndex();
        } else {
            previousIndex = currentTrackIndex - 1;
            if (previousIndex < 0) {
                previousIndex = playlist.tracks.size() - 1;
            }
        }
        playTrack(previousIndex);
    }

    private void playNext(boolean userInitiated) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || playlist.tracks.isEmpty()) {
            return;
        }

        int nextIndex = nextTrackIndex(userInitiated);
        if (nextIndex >= 0) {
            playTrack(nextIndex);
        } else {
            releaseMediaPlayer(true);
            statusView.setText("Playlist finished.");
            refreshTrackList();
            updatePlaybackUi();
        }
    }

    private int nextTrackIndex(boolean userInitiated) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || playlist.tracks.isEmpty()) {
            return -1;
        }

        if (shuffleEnabled && playlist.tracks.size() > 1) {
            return randomTrackIndex();
        }

        int nextIndex = currentTrackIndex + 1;
        if (nextIndex < playlist.tracks.size()) {
            return nextIndex;
        }

        if (userInitiated || repeatMode == RepeatMode.PLAYLIST) {
            return 0;
        }

        return -1;
    }

    private int randomTrackIndex() {
        Playlist playlist = currentPlaylist();
        if (playlist == null || playlist.tracks.isEmpty()) {
            return -1;
        }
        if (playlist.tracks.size() == 1) {
            return 0;
        }

        int nextIndex = currentTrackIndex;
        while (nextIndex == currentTrackIndex) {
            nextIndex = random.nextInt(playlist.tracks.size());
        }
        return nextIndex;
    }

    private void handleTrackCompleted() {
        if (repeatMode == RepeatMode.TRACK && currentTrackIndex >= 0) {
            playTrack(currentTrackIndex);
            return;
        }
        playNext(false);
    }

    private void releaseMediaPlayer(boolean clearTrack) {
        playerPrepared = false;
        if (mediaPlayer != null) {
            try {
                mediaPlayer.setOnCompletionListener(null);
                mediaPlayer.setOnPreparedListener(null);
                mediaPlayer.setOnErrorListener(null);
                mediaPlayer.stop();
            } catch (IllegalStateException ignored) {
            }
            mediaPlayer.release();
            mediaPlayer = null;
        }
        if (clearTrack) {
            currentTrackIndex = -1;
            seekBarSafeSet(0, 0);
            refreshTrackList();
        }
    }

    private void updateProgress() {
        if (mediaPlayer == null || !playerPrepared || userSeeking) {
            return;
        }

        try {
            int current = mediaPlayer.getCurrentPosition();
            int duration = mediaPlayer.getDuration();
            seekBar.setMax(duration);
            seekBar.setProgress(current);
            elapsedView.setText(formatTime(current));
            durationView.setText(formatTime(duration));
            playPauseButton.setText(mediaPlayer.isPlaying() ? "Pause" : "Play");
        } catch (IllegalStateException ignored) {
        }
    }

    private void updatePlaybackUi() {
        Playlist playlist = currentPlaylist();
        boolean hasTracks = playlist != null && !playlist.tracks.isEmpty();
        boolean hasMultipleTracks = playlist != null && playlist.tracks.size() > 1;

        addTracksButton.setEnabled(playlist != null);
        deletePlaylistButton.setEnabled(playlists.size() > 1);
        playPauseButton.setEnabled(hasTracks);
        previousButton.setEnabled(hasTracks);
        nextButton.setEnabled(hasTracks);
        shuffleButton.setEnabled(hasMultipleTracks);
        repeatButton.setEnabled(hasTracks);

        shuffleButton.setText(shuffleEnabled ? "Shuffle On" : "Shuffle Off");
        repeatButton.setText(repeatMode.label);
        playPauseButton.setText(mediaPlayer != null && playerPrepared && mediaPlayer.isPlaying() ? "Pause" : "Play");

        if (playlist == null) {
            nowPlayingView.setText("No playlist selected");
        } else if (currentTrackIndex >= 0 && currentTrackIndex < playlist.tracks.size()) {
            nowPlayingView.setText(playlist.tracks.get(currentTrackIndex).title);
        } else if (playlist.tracks.isEmpty()) {
            nowPlayingView.setText("No tracks in " + playlist.name);
        } else {
            nowPlayingView.setText(playlist.name);
        }

        refreshTrackSelection();
    }

    private void refreshPlaylistSpinner() {
        if (playlistAdapter == null) {
            return;
        }
        updatingPlaylistSpinner = true;
        playlistAdapter.clear();
        playlistAdapter.addAll(playlistNames());
        playlistAdapter.notifyDataSetChanged();
        if (!playlists.isEmpty()) {
            selectedPlaylistIndex = clamp(selectedPlaylistIndex, 0, playlists.size() - 1);
            playlistSpinner.setSelection(selectedPlaylistIndex, false);
        }
        updatingPlaylistSpinner = false;
    }

    private void refreshTrackList() {
        if (trackAdapter == null) {
            return;
        }

        trackAdapter.clear();
        Playlist playlist = currentPlaylist();
        if (playlist != null) {
            for (int i = 0; i < playlist.tracks.size(); i++) {
                String prefix = i == currentTrackIndex ? "> " : "";
                trackAdapter.add(prefix + playlist.tracks.get(i).title);
            }
        }
        trackAdapter.notifyDataSetChanged();
        refreshTrackSelection();
    }

    private void refreshTrackSelection() {
        if (trackListView == null) {
            return;
        }
        if (currentTrackIndex >= 0) {
            trackListView.setItemChecked(currentTrackIndex, true);
        } else {
            trackListView.clearChoices();
        }
        if (trackAdapter != null) {
            trackAdapter.notifyDataSetChanged();
        }
    }

    private void seekBarSafeSet(int max, int progress) {
        if (seekBar != null) {
            seekBar.setMax(max);
            seekBar.setProgress(progress);
        }
        if (elapsedView != null) {
            elapsedView.setText("0:00");
        }
        if (durationView != null) {
            durationView.setText("0:00");
        }
    }

    private void loadState() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        selectedPlaylistIndex = prefs.getInt(KEY_SELECTED_PLAYLIST, 0);
        shuffleEnabled = prefs.getBoolean(KEY_SHUFFLE, false);
        repeatMode = parseRepeatMode(prefs.getString(KEY_REPEAT_MODE, RepeatMode.OFF.name()));

        String storedPlaylists = prefs.getString(KEY_PLAYLISTS, null);
        if (storedPlaylists != null) {
            try {
                JSONArray playlistArray = new JSONArray(storedPlaylists);
                for (int i = 0; i < playlistArray.length(); i++) {
                    JSONObject playlistObject = playlistArray.getJSONObject(i);
                    Playlist playlist = new Playlist(playlistObject.optString("name", "Playlist " + (i + 1)));
                    JSONArray trackArray = playlistObject.optJSONArray("tracks");
                    if (trackArray != null) {
                        for (int j = 0; j < trackArray.length(); j++) {
                            JSONObject trackObject = trackArray.getJSONObject(j);
                            String title = trackObject.optString("title", "Track " + (j + 1));
                            String uri = trackObject.optString("uri", "");
                            if (!uri.isEmpty()) {
                                playlist.tracks.add(new Track(title, uri));
                            }
                        }
                    }
                    playlists.add(playlist);
                }
            } catch (JSONException ignored) {
                playlists.clear();
            }
        }

        if (playlists.isEmpty()) {
            playlists.add(new Playlist("Favorites"));
        }
        selectedPlaylistIndex = clamp(selectedPlaylistIndex, 0, playlists.size() - 1);
    }

    private void saveState() {
        JSONArray playlistArray = new JSONArray();
        try {
            for (Playlist playlist : playlists) {
                JSONObject playlistObject = new JSONObject();
                playlistObject.put("name", playlist.name);

                JSONArray trackArray = new JSONArray();
                for (Track track : playlist.tracks) {
                    JSONObject trackObject = new JSONObject();
                    trackObject.put("title", track.title);
                    trackObject.put("uri", track.uri);
                    trackArray.put(trackObject);
                }

                playlistObject.put("tracks", trackArray);
                playlistArray.put(playlistObject);
            }
        } catch (JSONException ignored) {
            return;
        }

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(KEY_PLAYLISTS, playlistArray.toString())
                .putInt(KEY_SELECTED_PLAYLIST, selectedPlaylistIndex)
                .putString(KEY_REPEAT_MODE, repeatMode.name())
                .putBoolean(KEY_SHUFFLE, shuffleEnabled)
                .apply();
    }

    private String resolveDisplayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameColumn >= 0) {
                    String name = cursor.getString(nameColumn);
                    if (name != null && !name.trim().isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (RuntimeException ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }

        String fallback = uri.getLastPathSegment();
        return fallback == null || fallback.trim().isEmpty() ? "Untitled track" : fallback;
    }

    private boolean containsTrack(Playlist playlist, String uri) {
        for (Track track : playlist.tracks) {
            if (track.uri.equals(uri)) {
                return true;
            }
        }
        return false;
    }

    private boolean playlistNameExists(String name) {
        for (Playlist playlist : playlists) {
            if (playlist.name.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    private List<String> playlistNames() {
        ArrayList<String> names = new ArrayList<>();
        for (Playlist playlist : playlists) {
            names.add(playlist.name + " (" + playlist.tracks.size() + ")");
        }
        return names;
    }

    private Playlist currentPlaylist() {
        if (selectedPlaylistIndex < 0 || selectedPlaylistIndex >= playlists.size()) {
            return null;
        }
        return playlists.get(selectedPlaylistIndex);
    }

    private RepeatMode parseRepeatMode(String value) {
        try {
            return RepeatMode.valueOf(value);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return RepeatMode.OFF;
        }
    }

    private String formatTime(int millis) {
        int totalSeconds = Math.max(0, millis / 1000);
        return String.format(Locale.US, "%d:%02d", totalSeconds / 60, totalSeconds % 60);
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private LinearLayout horizontalRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView label(String text, int sp, int colorResource) {
        TextView textView = new TextView(this);
        textView.setText(text);
        textView.setTextSize(sp);
        textView.setTextColor(getColor(colorResource));
        return textView;
    }

    private Button button(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setMinHeight(dp(44));
        return button;
    }

    private LinearLayout.LayoutParams matchWrapParams() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
    }

    private LinearLayout.LayoutParams matchWrapParamsWithTopMargin(int topMarginDp) {
        LinearLayout.LayoutParams params = matchWrapParams();
        params.topMargin = dp(topMarginDp);
        return params;
    }

    private LinearLayout.LayoutParams wrapButtonParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        params.leftMargin = dp(8);
        return params;
    }

    private LinearLayout.LayoutParams equalButtonParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
        );
        params.leftMargin = dp(4);
        params.rightMargin = dp(4);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private enum RepeatMode {
        OFF("Repeat Off"),
        PLAYLIST("Repeat Playlist"),
        TRACK("Repeat Track");

        private final String label;

        RepeatMode(String label) {
            this.label = label;
        }

        private RepeatMode next() {
            switch (this) {
                case OFF:
                    return PLAYLIST;
                case PLAYLIST:
                    return TRACK;
                case TRACK:
                default:
                    return OFF;
            }
        }
    }

    private static final class Playlist {
        private final String name;
        private final ArrayList<Track> tracks = new ArrayList<>();

        private Playlist(String name) {
            this.name = name;
        }
    }

    private static final class Track {
        private final String title;
        private final String uri;

        private Track(String title, String uri) {
            this.title = title;
            this.uri = uri;
        }
    }
}
