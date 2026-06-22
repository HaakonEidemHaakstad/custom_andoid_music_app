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
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public class MainActivity extends Activity {
    private static final int REQUEST_ADD_TRACKS = 100;
    private static final String PREFS_NAME = "music_player";
    private static final String KEY_PLAYLISTS = "playlists";
    private static final String KEY_LIBRARY = "library";
    private static final String KEY_SELECTED_PLAYLIST = "selected_playlist";
    private static final String KEY_REPEAT_MODE = "repeat_mode";
    private static final String KEY_SHUFFLE = "shuffle";
    private static final int PROGRESS_UPDATE_INTERVAL_MS = 250;

    private final ArrayList<Playlist> playlists = new ArrayList<>();
    private final ArrayList<LibraryTrack> libraryTracks = new ArrayList<>();
    private final Playlist libraryPlaybackPlaylist = new Playlist("None");
    private final ArrayList<Integer> visibleTrackIndices = new ArrayList<>();
    private final HashSet<Integer> selectedTrackIndices = new HashSet<>();
    private final Handler progressHandler = new Handler(Looper.getMainLooper());
    private final Handler fadeHandler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    private ArrayAdapter<String> playlistAdapter;
    private ArrayAdapter<String> trackAdapter;
    private Spinner playlistSpinner;
    private ListView trackListView;
    private EditText trackSearchInput;
    private TextView nowPlayingView;
    private TextView statusView;
    private TextView elapsedView;
    private TextView durationView;
    private SeekBar seekBar;
    private ImageButton playPauseButton;
    private ImageButton previousButton;
    private ImageButton nextButton;
    private ImageButton shuffleButton;
    private ImageButton repeatButton;
    private ImageButton deletePlaylistButton;
    private ImageButton addTracksButton;
    private ImageButton addFromLibraryButton;
    private ImageButton sortTracksButton;
    private ImageButton selectTracksButton;
    private ImageButton batchKeywordsButton;

    private MediaPlayer mediaPlayer;
    private MediaPlayer fadingOutPlayer;
    private Track fadingOutTrack;
    private int fadingOutClipStartPositionMs;
    private int fadingOutStartPositionMs;
    private int fadingOutEndPositionMs;
    private boolean playerPrepared;
    private boolean userSeeking;
    private boolean shuffleEnabled;
    private boolean updatingPlaylistSpinner;
    private boolean fadeUpdatesScheduled;
    private boolean trackSelectionMode;
    private RepeatMode repeatMode = RepeatMode.OFF;
    private int selectedPlaylistIndex;
    private int currentTrackIndex = -1;

    private final Runnable progressUpdater = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            progressHandler.postDelayed(this, PROGRESS_UPDATE_INTERVAL_MS);
        }
    };

    private final Runnable fadeUpdater = new Runnable() {
        @Override
        public void run() {
            if (updateFadeVolumes()) {
                fadeHandler.postDelayed(this, 50);
            } else {
                fadeUpdatesScheduled = false;
            }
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
        cancelFadeUpdates();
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

        int added = 0;
        ClipData clipData = data.getClipData();
        if (clipData != null) {
            for (int i = 0; i < clipData.getItemCount(); i++) {
                if (addLibraryTrackFromUri(clipData.getItemAt(i).getUri(), data.getFlags())) {
                    added++;
                }
            }
        } else if (data.getData() != null) {
            if (addLibraryTrackFromUri(data.getData(), data.getFlags())) {
                added++;
            }
        }

        if (added > 0) {
            statusView.setText("Imported " + added + " track" + (added == 1 ? "" : "s") + " to the library.");
            syncLibraryPlaybackPlaylist();
            saveState();
            refreshPlaylistSpinner();
            refreshTrackList();
            updatePlaybackUi();
        } else {
            statusView.setText("No new library tracks were imported.");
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

        ImageButton addPlaylistButton = iconButton(R.drawable.ic_add, "New playlist");
        playlistRow.addView(addPlaylistButton, wrapIconButtonParams());

        deletePlaylistButton = iconButton(R.drawable.ic_delete, "Delete playlist");
        playlistRow.addView(deletePlaylistButton, wrapIconButtonParams());

        LinearLayout trackActionRow = horizontalRow();
        root.addView(trackActionRow, matchWrapParamsWithTopMargin(6));
        addTracksButton = iconButton(R.drawable.ic_import, "Import MP3s");
        addFromLibraryButton = iconButton(R.drawable.ic_library_add, "Add from library");
        sortTracksButton = iconButton(R.drawable.ic_sort, "Sort tracks");
        selectTracksButton = iconButton(R.drawable.ic_checklist, "Select tracks");
        batchKeywordsButton = iconButton(R.drawable.ic_label, "Assign keywords to selected tracks");
        trackActionRow.addView(addTracksButton, equalButtonParams());
        trackActionRow.addView(addFromLibraryButton, equalButtonParams());
        trackActionRow.addView(sortTracksButton, equalButtonParams());
        trackActionRow.addView(selectTracksButton, equalButtonParams());
        trackActionRow.addView(batchKeywordsButton, equalButtonParams());

        trackSearchInput = new EditText(this);
        trackSearchInput.setSingleLine(true);
        trackSearchInput.setHint("Search title or keyword");
        root.addView(trackSearchInput, matchWrapParamsWithTopMargin(10));

        trackAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_activated_1, new ArrayList<String>());
        trackListView = new ListView(this);
        trackListView.setAdapter(trackAdapter);
        trackListView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        trackListView.setBackgroundColor(getColor(R.color.surface_alt));
        LinearLayout.LayoutParams trackListParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
        );
        trackListParams.topMargin = dp(14);
        root.addView(trackListView, trackListParams);

        LinearLayout bottomControls = new LinearLayout(this);
        bottomControls.setOrientation(LinearLayout.VERTICAL);
        root.addView(bottomControls, matchWrapParamsWithTopMargin(10));

        statusView = label("", 14, R.color.muted_ink);
        statusView.setGravity(Gravity.CENTER_HORIZONTAL);
        bottomControls.addView(statusView, matchWrapParams());

        nowPlayingView = label("Nothing playing", 18, R.color.ink);
        nowPlayingView.setGravity(Gravity.CENTER_HORIZONTAL);
        bottomControls.addView(nowPlayingView, matchWrapParamsWithTopMargin(8));

        seekBar = new SeekBar(this);
        bottomControls.addView(seekBar, matchWrapParamsWithTopMargin(8));

        LinearLayout timeRow = horizontalRow();
        bottomControls.addView(timeRow, matchWrapParams());
        elapsedView = label("0:00", 13, R.color.muted_ink);
        durationView = label("0:00", 13, R.color.muted_ink);
        durationView.setGravity(Gravity.END);
        timeRow.addView(elapsedView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        timeRow.addView(durationView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout transportRow = horizontalRow();
        transportRow.setGravity(Gravity.CENTER);
        bottomControls.addView(transportRow, matchWrapParamsWithTopMargin(8));
        previousButton = iconButton(R.drawable.ic_skip_next, "Previous track");
        playPauseButton = iconButton(R.drawable.ic_play, "Play");
        nextButton = iconButton(R.drawable.ic_skip_previous, "Next track");
        transportRow.addView(previousButton, equalButtonParams());
        transportRow.addView(playPauseButton, equalButtonParams());
        transportRow.addView(nextButton, equalButtonParams());

        LinearLayout modeRow = horizontalRow();
        modeRow.setGravity(Gravity.CENTER);
        bottomControls.addView(modeRow, matchWrapParamsWithTopMargin(8));
        shuffleButton = iconButton(R.drawable.ic_shuffle, "Shuffle off");
        repeatButton = iconButton(R.drawable.ic_repeat, "Repeat off");
        modeRow.addView(shuffleButton, equalButtonParams());
        modeRow.addView(repeatButton, equalButtonParams());

        bindInteractions(addPlaylistButton);
    }

    private void bindInteractions(ImageButton addPlaylistButton) {
        playlistSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                int playlistIndex = position - 1;
                if (updatingPlaylistSpinner || playlistIndex == selectedPlaylistIndex) {
                    return;
                }
                releaseMediaPlayer(true);
                selectedPlaylistIndex = playlistIndex;
                setTrackSelectionMode(false);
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
        addFromLibraryButton.setOnClickListener(view -> showAddFromLibraryDialog());
        sortTracksButton.setOnClickListener(view -> showTrackSortDialog());
        selectTracksButton.setOnClickListener(view -> setTrackSelectionMode(!trackSelectionMode));
        batchKeywordsButton.setOnClickListener(view -> showBatchAssignKeywordsDialog());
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

        trackSearchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                refreshTrackList();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        trackListView.setOnItemClickListener((parent, view, position, id) -> {
            int trackIndex = visibleTrackIndex(position);
            if (trackIndex >= 0) {
                if (trackSelectionMode) {
                    if (selectedTrackIndices.contains(trackIndex)) {
                        selectedTrackIndices.remove(trackIndex);
                    } else {
                        selectedTrackIndices.add(trackIndex);
                    }
                    updatePlaybackUi();
                } else {
                    playTrack(trackIndex);
                }
            }
        });
        trackListView.setOnItemLongClickListener((parent, view, position, id) -> {
            int trackIndex = visibleTrackIndex(position);
            if (trackIndex >= 0) {
                showTrackOptionsDialog(trackIndex);
            }
            return true;
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    int startPosition = startPositionForTrack(currentTrack(), seekBar.getMax());
                    elapsedView.setText(formatTime(Math.max(startPosition, progress)));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (mediaPlayer != null && playerPrepared) {
                    Track track = currentTrack();
                    int startPosition = startPositionForTrack(track, seekBar.getMax());
                    mediaPlayer.seekTo(Math.max(startPosition, seekBar.getProgress()));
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
        if (isLibraryView() || selectedPlaylistIndex < 0 || selectedPlaylistIndex >= playlists.size()) {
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
                    selectedPlaylistIndex = playlists.isEmpty() ? -1 : Math.max(0, selectedPlaylistIndex - 1);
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

    private void showTrackOptionsDialog(int trackIndex) {
        if (isLibraryView()) {
            showLibraryTrackOptionsDialog(trackIndex, () -> {
                syncLibraryPlaybackPlaylist();
                refreshTrackList();
                updatePlaybackUi();
            });
            return;
        }

        Playlist playlist = currentPlaylist();
        if (playlist == null || trackIndex < 0 || trackIndex >= playlist.tracks.size()) {
            return;
        }

        Track track = playlist.tracks.get(trackIndex);
        new AlertDialog.Builder(this)
                .setTitle(track.title)
                .setItems(new String[]{
                        "Move up",
                        "Move down",
                        "Edit keywords",
                        "Set start time",
                        "Set stop time",
                        "Set fade in",
                        "Set fade out",
                        "Remove from playlist"
                }, (dialog, which) -> {
                    if (which == 0) {
                        moveTrack(trackIndex, trackIndex - 1);
                    } else if (which == 1) {
                        moveTrack(trackIndex, trackIndex + 1);
                    } else if (which == 2) {
                        showEditKeywordsDialog(trackIndex);
                    } else if (which == 3) {
                        showEditClipPositionDialog(trackIndex, true);
                    } else if (which == 4) {
                        showEditClipPositionDialog(trackIndex, false);
                    } else if (which == 5) {
                        showEditFadeDialog(trackIndex, true);
                    } else if (which == 6) {
                        showEditFadeDialog(trackIndex, false);
                    } else {
                        confirmRemoveTrack(trackIndex);
                    }
                })
                .show();
    }

    private void showTrackSortDialog() {
        if (isLibraryView()) {
            return;
        }
        Playlist playlist = currentPlaylist();
        if (playlist == null || playlist.tracks.isEmpty()) {
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Sort tracks")
                .setItems(new String[]{"Newest added", "Oldest added", "Reset to original order"}, (dialog, which) -> {
                    if (which == 0) {
                        sortTracks(TrackSort.NEWEST);
                    } else if (which == 1) {
                        sortTracks(TrackSort.OLDEST);
                    } else {
                        sortTracks(TrackSort.ORIGINAL);
                    }
                })
                .show();
    }

    private void showAddFromLibraryDialog() {
        if (isLibraryView()) {
            return;
        }
        if (libraryTracks.isEmpty()) {
            statusView.setText("The library is empty. Import MP3s first.");
            return;
        }

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);

        TextView helper = label("Search by title or keyword. Tap a track to add it; long-press to edit its library keywords.", 14, R.color.muted_ink);
        content.addView(helper, matchWrapParams());

        EditText searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setHint("Search library");
        content.addView(searchInput, matchWrapParamsWithTopMargin(8));

        ArrayAdapter<String> libraryAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        ListView libraryListView = new ListView(this);
        libraryListView.setAdapter(libraryAdapter);
        libraryListView.setBackgroundColor(getColor(R.color.surface_alt));
        content.addView(libraryListView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(320)
        ));

        ArrayList<Integer> visibleLibraryIndices = new ArrayList<>();
        Runnable refreshLibraryList = () -> {
            String query = searchInput.getText().toString().trim().toLowerCase(Locale.US);
            libraryAdapter.clear();
            visibleLibraryIndices.clear();
            for (int i = 0; i < libraryTracks.size(); i++) {
                LibraryTrack track = libraryTracks.get(i);
                if (libraryTrackMatchesSearch(track, query)) {
                    visibleLibraryIndices.add(i);
                    libraryAdapter.add(formatLibraryTrackItem(track));
                }
            }
            libraryAdapter.notifyDataSetChanged();
        };

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                refreshLibraryList.run();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        libraryListView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= visibleLibraryIndices.size()) {
                return;
            }
            int libraryTrackIndex = visibleLibraryIndices.get(position);
            if (addLibraryTrackToPlaylist(libraryTrackIndex)) {
                saveState();
                refreshTrackList();
                updatePlaybackUi();
                statusView.setText("Added " + libraryTracks.get(libraryTrackIndex).title + " to this playlist.");
            } else {
                statusView.setText("That track is already in this playlist.");
            }
        });
        libraryListView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < visibleLibraryIndices.size()) {
                showLibraryTrackOptionsDialog(visibleLibraryIndices.get(position), refreshLibraryList);
            }
            return true;
        });

        refreshLibraryList.run();
        new AlertDialog.Builder(this)
                .setTitle("Add from library")
                .setView(content)
                .setNegativeButton("Done", null)
                .show();
    }

    private void showLibraryTrackOptionsDialog(int libraryTrackIndex, Runnable onChanged) {
        if (libraryTrackIndex < 0 || libraryTrackIndex >= libraryTracks.size()) {
            return;
        }

        LibraryTrack track = libraryTracks.get(libraryTrackIndex);
        new AlertDialog.Builder(this)
                .setTitle(track.title)
                .setItems(new String[]{"Edit library keywords"}, (dialog, which) -> showEditLibraryKeywordsDialog(libraryTrackIndex, onChanged))
                .show();
    }

    private void showEditLibraryKeywordsDialog(int libraryTrackIndex, Runnable onChanged) {
        if (libraryTrackIndex < 0 || libraryTrackIndex >= libraryTracks.size()) {
            return;
        }

        LibraryTrack track = libraryTracks.get(libraryTrackIndex);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);

        TextView helper = label("Use comma-separated keywords. These are searchable when adding the track to a playlist.", 14, R.color.muted_ink);
        content.addView(helper, matchWrapParams());

        EditText keywordInput = new EditText(this);
        keywordInput.setSingleLine(false);
        keywordInput.setMinLines(2);
        keywordInput.setHint("progressive, trance");
        keywordInput.setText(joinKeywords(track.keywords));
        content.addView(keywordInput, matchWrapParamsWithTopMargin(8));

        new AlertDialog.Builder(this)
                .setTitle("Library keywords")
                .setView(content)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dialog, which) -> {
                    track.keywords.clear();
                    track.keywords.addAll(parseKeywords(keywordInput.getText().toString()));
                    syncLibraryPlaybackPlaylist();
                    saveState();
                    refreshTrackList();
                    updatePlaybackUi();
                    onChanged.run();
                    statusView.setText("Updated library keywords.");
                })
                .show();
    }

    private void moveTrack(int fromIndex, int toIndex) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || fromIndex < 0 || fromIndex >= playlist.tracks.size()) {
            return;
        }
        if (toIndex < 0 || toIndex >= playlist.tracks.size()) {
            statusView.setText(toIndex < 0 ? "This track is already first." : "This track is already last.");
            return;
        }

        Track playingTrack = currentTrack();
        Track track = playlist.tracks.remove(fromIndex);
        playlist.tracks.add(toIndex, track);
        setOriginalTrackOrder(playlist);
        updateCurrentTrackIndex(playingTrack);
        saveState();
        refreshTrackList();
        updatePlaybackUi();
        statusView.setText("Updated playlist order.");
    }

    private void sortTracks(TrackSort sort) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || playlist.tracks.size() < 2) {
            return;
        }

        Track playingTrack = currentTrack();
        if (sort == TrackSort.NEWEST) {
            Collections.sort(playlist.tracks, Comparator
                    .comparingLong((Track track) -> track.addedAtMillis)
                    .reversed()
                    .thenComparingLong(track -> track.originalOrder));
        } else if (sort == TrackSort.OLDEST) {
            Collections.sort(playlist.tracks, Comparator
                    .comparingLong((Track track) -> track.addedAtMillis)
                    .thenComparingLong(track -> track.originalOrder));
        } else {
            Collections.sort(playlist.tracks, Comparator.comparingLong(track -> track.originalOrder));
        }

        updateCurrentTrackIndex(playingTrack);
        saveState();
        refreshTrackList();
        updatePlaybackUi();
        statusView.setText(sort.label);
    }

    private void showEditClipPositionDialog(int trackIndex, boolean isStartPosition) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || trackIndex < 0 || trackIndex >= playlist.tracks.size()) {
            return;
        }

        Track track = playlist.tracks.get(trackIndex);
        int currentPositionMs = isStartPosition ? track.startPositionMs : track.stopPositionMs;
        String positionLabel = isStartPosition ? "Start time" : "Stop time";
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);

        String helperText = isStartPosition
                ? "Leave blank to start at the beginning. Enter seconds or minutes:seconds (for example, 60 or 1:00)."
                : "Leave blank to stop at the source track's end. The stop time must be after the start time.";
        TextView helper = label(helperText, 14, R.color.muted_ink);
        content.addView(helper, matchWrapParams());

        EditText positionInput = new EditText(this);
        positionInput.setSingleLine(true);
        positionInput.setInputType(InputType.TYPE_CLASS_TEXT);
        positionInput.setHint(isStartPosition ? "Beginning" : "Source track end");
        if (currentPositionMs > 0) {
            positionInput.setText(formatTime(currentPositionMs));
            positionInput.setSelection(positionInput.getText().length());
        }
        content.addView(positionInput, matchWrapParamsWithTopMargin(8));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(positionLabel)
                .setView(content)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .create();

        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int positionMs = parsePlayDurationMillis(positionInput.getText().toString());
            if (positionMs < 0) {
                positionInput.setError("Use seconds or minutes:seconds, greater than zero");
                return;
            }
            if (isStartPosition && track.stopPositionMs > 0 && positionMs >= track.stopPositionMs) {
                positionInput.setError("Start time must be before the stop time");
                return;
            }
            if (!isStartPosition && positionMs > 0 && positionMs <= track.startPositionMs) {
                positionInput.setError("Stop time must be after the start time");
                return;
            }

            if (isStartPosition) {
                track.startPositionMs = positionMs;
            } else {
                track.stopPositionMs = positionMs;
            }
            saveState();
            refreshTrackList();
            updatePlaybackUi();
            statusView.setText(positionMs == 0
                    ? (isStartPosition ? "This track starts at the beginning." : "This track stops at its source end.")
                    : (isStartPosition ? "This track starts at " : "This track stops at ") + formatTime(positionMs) + ".");
            dialog.dismiss();
        }));

        dialog.show();
    }

    private void showEditFadeDialog(int trackIndex, boolean fadeIn) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || trackIndex < 0 || trackIndex >= playlist.tracks.size()) {
            return;
        }

        Track track = playlist.tracks.get(trackIndex);
        int currentFadeMs = fadeIn ? track.fadeInMs : track.fadeOutMs;
        String fadeLabel = fadeIn ? "Fade in" : "Fade out";

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);

        String helperText = fadeIn
                ? "Leave blank for no fade. Enter seconds or minutes:seconds (for example, 5 or 0:05)."
                : "Leave blank for no fade. The next track begins when this fade starts.";
        TextView helper = label(helperText, 14, R.color.muted_ink);
        content.addView(helper, matchWrapParams());

        EditText fadeInput = new EditText(this);
        fadeInput.setSingleLine(true);
        fadeInput.setInputType(InputType.TYPE_CLASS_TEXT);
        fadeInput.setHint("No fade");
        if (currentFadeMs > 0) {
            fadeInput.setText(formatTime(currentFadeMs));
            fadeInput.setSelection(fadeInput.getText().length());
        }
        content.addView(fadeInput, matchWrapParamsWithTopMargin(8));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(fadeLabel)
                .setView(content)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .create();

        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int fadeMs = parsePlayDurationMillis(fadeInput.getText().toString());
            if (fadeMs < 0) {
                fadeInput.setError("Use seconds or minutes:seconds, greater than zero");
                return;
            }

            if (fadeIn) {
                track.fadeInMs = fadeMs;
            } else {
                track.fadeOutMs = fadeMs;
            }
            saveState();
            refreshTrackList();
            updatePlaybackUi();
            scheduleFadeUpdates();
            statusView.setText(fadeMs == 0 ? fadeLabel + " removed." : fadeLabel + " set to " + formatTime(fadeMs) + ".");
            dialog.dismiss();
        }));

        dialog.show();
    }

    private void showEditKeywordsDialog(int trackIndex) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || trackIndex < 0 || trackIndex >= playlist.tracks.size()) {
            return;
        }

        Track track = playlist.tracks.get(trackIndex);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);

        TextView helper = label("Use comma-separated keywords.", 14, R.color.muted_ink);
        content.addView(helper, matchWrapParams());

        EditText keywordInput = new EditText(this);
        keywordInput.setSingleLine(false);
        keywordInput.setMinLines(2);
        keywordInput.setHint("progressive, trance");
        keywordInput.setText(joinKeywords(track.keywords));
        content.addView(keywordInput, matchWrapParamsWithTopMargin(8));

        ArrayList<String> quickKeywords = allKnownKeywords();
        if (!quickKeywords.isEmpty()) {
            TextView quickLabel = label("Quick access", 14, R.color.muted_ink);
            content.addView(quickLabel, matchWrapParamsWithTopMargin(12));

            ScrollView keywordScroll = new ScrollView(this);
            LinearLayout keywordList = new LinearLayout(this);
            keywordList.setOrientation(LinearLayout.VERTICAL);
            keywordScroll.addView(keywordList);
            content.addView(keywordScroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(180)
            ));

            for (String keyword : quickKeywords) {
                Button keywordButton = button("#" + keyword);
                keywordButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                keywordButton.setOnClickListener(view -> addKeywordToInput(keywordInput, keyword));
                keywordList.addView(keywordButton, matchWrapParamsWithTopMargin(4));
            }
        }

        new AlertDialog.Builder(this)
                .setTitle("Keywords")
                .setView(content)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dialog, which) -> {
                    track.keywords.clear();
                    track.keywords.addAll(parseKeywords(keywordInput.getText().toString()));
                    saveState();
                    refreshTrackList();
                    updatePlaybackUi();
                    statusView.setText("Updated keywords.");
                })
                .show();
    }

    private void setTrackSelectionMode(boolean enabled) {
        trackSelectionMode = enabled;
        if (!enabled) {
            selectedTrackIndices.clear();
        }
        if (trackListView != null) {
            trackAdapter = new ArrayAdapter<>(
                    this,
                    enabled
                            ? android.R.layout.simple_list_item_multiple_choice
                            : android.R.layout.simple_list_item_activated_1,
                    new ArrayList<String>()
            );
            trackListView.setAdapter(trackAdapter);
            trackListView.setChoiceMode(enabled ? ListView.CHOICE_MODE_MULTIPLE : ListView.CHOICE_MODE_SINGLE);
        }
        refreshTrackList();
        updatePlaybackUi();
    }

    private void showBatchAssignKeywordsDialog() {
        if (!trackSelectionMode || selectedTrackIndices.isEmpty()) {
            return;
        }

        Playlist playlist = currentPlaylist();
        if (playlist == null) {
            return;
        }

        EditText keywordInput = new EditText(this);
        keywordInput.setSingleLine(false);
        keywordInput.setMinLines(2);
        keywordInput.setHint("progressive, trance");

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Assign keywords")
                .setMessage("New comma-separated keywords will be added to all " + selectedTrackIndices.size() + " selected tracks. Existing keywords are preserved.")
                .setView(keywordInput)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Apply", null)
                .create();

        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            ArrayList<String> keywords = parseKeywords(keywordInput.getText().toString());
            if (keywords.isEmpty()) {
                keywordInput.setError("Enter at least one keyword");
                return;
            }

            int updated = 0;
            for (Integer trackIndex : new ArrayList<>(selectedTrackIndices)) {
                if (isLibraryView()) {
                    if (trackIndex < 0 || trackIndex >= libraryTracks.size()) {
                        continue;
                    }
                    for (String keyword : keywords) {
                        addNormalizedKeyword(libraryTracks.get(trackIndex).keywords, keyword);
                    }
                } else {
                    if (trackIndex < 0 || trackIndex >= playlist.tracks.size()) {
                        continue;
                    }
                    for (String keyword : keywords) {
                        addNormalizedKeyword(playlist.tracks.get(trackIndex).keywords, keyword);
                    }
                }
                updated++;
            }

            if (isLibraryView()) {
                syncLibraryPlaybackPlaylist();
            }
            saveState();
            setTrackSelectionMode(false);
            statusView.setText("Assigned keywords to " + updated + " track" + (updated == 1 ? "" : "s") + ".");
            dialog.dismiss();
        }));

        dialog.show();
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

    private boolean addLibraryTrackFromUri(Uri uri, int flags) {
        if (uri == null || containsLibraryTrack(uri.toString())) {
            return false;
        }

        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
                return false;
            }
        }

        libraryTracks.add(new LibraryTrack(resolveDisplayName(uri), uri.toString()));
        return true;
    }

    private boolean addLibraryTrackToPlaylist(int libraryTrackIndex) {
        Playlist playlist = currentPlaylist();
        if (isLibraryView() || playlist == null || libraryTrackIndex < 0 || libraryTrackIndex >= libraryTracks.size()) {
            return false;
        }

        LibraryTrack libraryTrack = libraryTracks.get(libraryTrackIndex);
        if (containsTrack(playlist, libraryTrack.uri)) {
            return false;
        }

        Track track = new Track(libraryTrack.title, libraryTrack.uri, libraryTrack.keywords);
        track.originalOrder = nextOriginalOrder(playlist);
        track.addedAtMillis = nextAddedAtMillis(playlist);
        playlist.tracks.add(track);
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
            if (fadingOutPlayer != null && fadingOutPlayer.isPlaying()) {
                fadingOutPlayer.pause();
            }
            PlaybackService.stop(this);
        } else {
            mediaPlayer.start();
            if (fadingOutPlayer != null) {
                fadingOutPlayer.start();
            }
            Track track = currentTrack();
            PlaybackService.start(this, mediaPlayer, track == null ? "Playing music" : track.title);
            scheduleFadeUpdates();
        }
        updatePlaybackUi();
    }

    private void playTrack(int index) {
        releaseMediaPlayer(false);
        prepareTrack(index);
    }

    private void prepareTrack(int index) {
        Playlist playlist = currentPlaylist();
        if (playlist == null || index < 0 || index >= playlist.tracks.size()) {
            return;
        }

        Track track = playlist.tracks.get(index);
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
            if (mediaPlayer != mp) {
                mp.release();
                return;
            }
            int stopPosition = stopPositionForTrack(track, mp.getDuration());
            int startPosition = startPositionForTrack(track, stopPosition);
            seekBar.setMax(stopPosition);
            seekBar.setProgress(startPosition);
            elapsedView.setText(formatTime(startPosition));
            durationView.setText(formatTime(stopPosition));
            if (startPosition > 0) {
                mp.setOnSeekCompleteListener(seekedPlayer -> {
                    if (mediaPlayer == seekedPlayer) {
                        startPreparedTrack(seekedPlayer, track);
                    } else {
                        seekedPlayer.release();
                    }
                });
                mp.seekTo(startPosition);
            } else {
                startPreparedTrack(mp, track);
            }
        });
        nextPlayer.setOnCompletionListener(mp -> {
            if (mediaPlayer == mp) {
                handleTrackCompleted();
            }
        });
        nextPlayer.setOnErrorListener((mp, what, extra) -> {
            if (mediaPlayer != mp) {
                mp.release();
                return true;
            }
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

    private void startPreparedTrack(MediaPlayer player, Track track) {
        if (mediaPlayer != player) {
            return;
        }
        player.setOnSeekCompleteListener(null);
        playerPrepared = true;
        int startingPosition = player.getCurrentPosition();
        float startingVolume = volumeForPosition(track, startingPosition, player.getDuration());
        player.setVolume(startingVolume, startingVolume);
        player.start();
        PlaybackService.start(this, player, track.title);
        statusView.setText("");
        updatePlaybackUi();
        scheduleFadeUpdates();
    }

    private void startCrossfade(
            int nextIndex,
            Track outgoingTrack,
            int outgoingClipStartPositionMs,
            int outgoingStartPositionMs,
            int outgoingEndPositionMs
    ) {
        if (mediaPlayer == null || !playerPrepared || fadingOutPlayer != null) {
            return;
        }

        fadingOutPlayer = mediaPlayer;
        fadingOutTrack = outgoingTrack;
        fadingOutClipStartPositionMs = outgoingClipStartPositionMs;
        fadingOutStartPositionMs = outgoingStartPositionMs;
        fadingOutEndPositionMs = outgoingEndPositionMs;
        try {
            fadingOutPlayer.setOnCompletionListener(null);
            fadingOutPlayer.setOnPreparedListener(null);
            fadingOutPlayer.setOnErrorListener(null);
        } catch (IllegalStateException ignored) {
        }

        mediaPlayer = null;
        playerPrepared = false;
        prepareTrack(nextIndex);
        scheduleFadeUpdates();
    }

    private void playPrevious() {
        Playlist playlist = currentPlaylist();
        if (playlist == null || playlist.tracks.isEmpty()) {
            return;
        }

        if (mediaPlayer != null && playerPrepared) {
            int stopPosition = stopPositionForTrack(currentTrack(), mediaPlayer.getDuration());
            int startPosition = startPositionForTrack(currentTrack(), stopPosition);
            if (mediaPlayer.getCurrentPosition() > startPosition + 3000) {
                mediaPlayer.seekTo(startPosition);
                return;
            }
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
        PlaybackService.stop(this);
        cancelFadeUpdates();
        releaseFadingOutPlayer();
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

    private void releaseFadingOutPlayer() {
        if (fadingOutPlayer != null) {
            try {
                fadingOutPlayer.setOnCompletionListener(null);
                fadingOutPlayer.setOnPreparedListener(null);
                fadingOutPlayer.setOnErrorListener(null);
                fadingOutPlayer.stop();
            } catch (IllegalStateException ignored) {
            }
            fadingOutPlayer.release();
            fadingOutPlayer = null;
        }
        fadingOutTrack = null;
        fadingOutClipStartPositionMs = 0;
        fadingOutStartPositionMs = 0;
        fadingOutEndPositionMs = 0;
    }

    private void scheduleFadeUpdates() {
        if (!fadeUpdatesScheduled) {
            fadeUpdatesScheduled = true;
            fadeHandler.post(fadeUpdater);
        }
    }

    private void cancelFadeUpdates() {
        fadeHandler.removeCallbacks(fadeUpdater);
        fadeUpdatesScheduled = false;
    }

    private boolean updateFadeVolumes() {
        boolean needsAnotherUpdate = false;

        if (mediaPlayer != null && playerPrepared) {
            try {
                Track track = currentTrack();
                int position = mediaPlayer.getCurrentPosition();
                int sourceDuration = mediaPlayer.getDuration();
                float volume = volumeForPosition(track, position, sourceDuration);
                mediaPlayer.setVolume(volume, volume);
                needsAnotherUpdate = mediaPlayer.isPlaying()
                        && hasActiveFadeAtPosition(track, position, sourceDuration);
            } catch (IllegalStateException ignored) {
            }
        }

        if (fadingOutPlayer != null) {
            try {
                int position = fadingOutPlayer.getCurrentPosition();
                if (position >= fadingOutEndPositionMs) {
                    releaseFadingOutPlayer();
                } else {
                    float volume = volumeForFadingOutPosition(
                            fadingOutTrack,
                            position,
                            fadingOutClipStartPositionMs,
                            fadingOutStartPositionMs,
                            fadingOutEndPositionMs
                    );
                    fadingOutPlayer.setVolume(volume, volume);
                    needsAnotherUpdate = needsAnotherUpdate || (fadingOutPlayer.isPlaying()
                            && hasActiveFadingOutFadeAtPosition(
                                    fadingOutTrack,
                                    position,
                                    fadingOutClipStartPositionMs,
                                    fadingOutStartPositionMs,
                                    fadingOutEndPositionMs
                            ));
                }
            } catch (IllegalStateException ignored) {
                releaseFadingOutPlayer();
            }
        }

        return needsAnotherUpdate;
    }

    private float volumeForPosition(Track track, int position, int sourceDuration) {
        if (track == null) {
            return 1f;
        }

        float volume = 1f;
        int stopPosition = stopPositionForTrack(track, sourceDuration);
        int startPosition = startPositionForTrack(track, stopPosition);
        if (track.fadeInMs > 0) {
            volume *= Math.min(1f, Math.max(0f, (position - startPosition) / (float) track.fadeInMs));
        }

        int fadeOutStartPosition = fadeOutStartPositionFor(track, sourceDuration);
        int fadeOutEndPosition = fadeOutEndPositionFor(track, sourceDuration);
        if (fadeOutStartPosition >= 0 && position >= fadeOutStartPosition) {
            volume *= fadeOutVolume(position, fadeOutStartPosition, fadeOutEndPosition);
        }
        return volume;
    }

    private float volumeForFadingOutPosition(
            Track track,
            int position,
            int clipStartPosition,
            int fadeOutStartPosition,
            int fadeOutEndPosition
    ) {
        if (track == null) {
            return 1f;
        }
        float volume = 1f;
        if (track.fadeInMs > 0) {
            volume *= Math.min(1f, Math.max(0f, (position - clipStartPosition) / (float) track.fadeInMs));
        }
        if (position >= fadeOutStartPosition) {
            volume *= fadeOutVolume(position, fadeOutStartPosition, fadeOutEndPosition);
        }
        return volume;
    }

    private float fadeOutVolume(int position, int fadeOutStartPosition, int fadeOutEndPosition) {
        int fadeOutLength = Math.max(1, fadeOutEndPosition - fadeOutStartPosition);
        return Math.min(1f, Math.max(0f, (fadeOutEndPosition - position) / (float) fadeOutLength));
    }

    private boolean hasActiveFadeAtPosition(Track track, int position, int sourceDuration) {
        if (track == null) {
            return false;
        }
        int stopPosition = stopPositionForTrack(track, sourceDuration);
        int startPosition = startPositionForTrack(track, stopPosition);
        if (track.fadeInMs > 0 && position < startPosition + track.fadeInMs) {
            return true;
        }
        int fadeOutStartPosition = fadeOutStartPositionFor(track, sourceDuration);
        int fadeOutEndPosition = fadeOutEndPositionFor(track, sourceDuration);
        return fadeOutStartPosition >= 0 && position >= fadeOutStartPosition && position < fadeOutEndPosition;
    }

    private boolean hasActiveFadingOutFadeAtPosition(
            Track track,
            int position,
            int clipStartPosition,
            int fadeOutStartPosition,
            int fadeOutEndPosition
    ) {
        if (track == null) {
            return false;
        }
        return (track.fadeInMs > 0 && position < clipStartPosition + track.fadeInMs)
                || (position >= fadeOutStartPosition && position < fadeOutEndPosition);
    }

    private int fadeOutStartPositionFor(Track track, int sourceDuration) {
        if (track == null || track.fadeOutMs <= 0 || sourceDuration <= 0) {
            return -1;
        }

        int stopPosition = stopPositionForTrack(track, sourceDuration);
        int startPosition = startPositionForTrack(track, stopPosition);
        return Math.max(startPosition, stopPosition - Math.min(track.fadeOutMs, stopPosition - startPosition));
    }

    private int fadeOutEndPositionFor(Track track, int sourceDuration) {
        int fadeOutStartPosition = fadeOutStartPositionFor(track, sourceDuration);
        if (fadeOutStartPosition < 0) {
            return 0;
        }
        return stopPositionForTrack(track, sourceDuration);
    }

    private void updateProgress() {
        if (mediaPlayer == null || !playerPrepared || userSeeking) {
            return;
        }

        try {
            int current = mediaPlayer.getCurrentPosition();
            int duration = mediaPlayer.getDuration();
            Track track = currentTrack();
            int stopPosition = stopPositionForTrack(track, duration);
            seekBar.setMax(stopPosition);
            seekBar.setProgress(Math.min(current, stopPosition));
            elapsedView.setText(formatTime(current));
            durationView.setText(formatTime(stopPosition));
            updateTransportIcons();

            if (track != null && mediaPlayer.isPlaying()) {
                int fadeOutStartPosition = fadeOutStartPositionFor(track, duration);
                int fadeOutEndPosition = fadeOutEndPositionFor(track, duration);
                if (fadeOutStartPosition >= 0 && current >= fadeOutStartPosition) {
                    scheduleFadeUpdates();
                    if (fadingOutPlayer == null && repeatMode != RepeatMode.TRACK) {
                        int nextIndex = nextTrackIndex(false);
                        if (nextIndex >= 0) {
                            int clipStartPosition = startPositionForTrack(track, stopPosition);
                            startCrossfade(
                                    nextIndex,
                                    track,
                                    clipStartPosition,
                                    fadeOutStartPosition,
                                    fadeOutEndPosition
                            );
                            return;
                        }
                    }
                }

                if (track.stopPositionMs > 0 && current >= stopPosition) {
                    playNext(false);
                }
            }
        } catch (IllegalStateException ignored) {
        }
    }

    private void updatePlaybackUi() {
        Playlist playlist = currentPlaylist();
        boolean hasTracks = playlist != null && !playlist.tracks.isEmpty();
        boolean hasMultipleTracks = playlist != null && playlist.tracks.size() > 1;

        addTracksButton.setEnabled(playlist != null);
        addFromLibraryButton.setEnabled(!isLibraryView() && !libraryTracks.isEmpty());
        addFromLibraryButton.setContentDescription("Add from library (" + libraryTracks.size() + " tracks)");
        sortTracksButton.setEnabled(!isLibraryView() && !trackSelectionMode && hasMultipleTracks);
        deletePlaylistButton.setEnabled(!isLibraryView());
        selectTracksButton.setEnabled(hasTracks);
        selectTracksButton.setImageResource(trackSelectionMode ? R.drawable.ic_close : R.drawable.ic_checklist);
        selectTracksButton.setContentDescription(trackSelectionMode ? "Cancel track selection" : "Select tracks");
        selectTracksButton.setColorFilter(getColor(trackSelectionMode ? R.color.accent : R.color.ink));
        batchKeywordsButton.setVisibility(trackSelectionMode ? View.VISIBLE : View.GONE);
        batchKeywordsButton.setEnabled(trackSelectionMode && !selectedTrackIndices.isEmpty());
        batchKeywordsButton.setContentDescription("Assign keywords to " + selectedTrackIndices.size() + " selected tracks");
        playPauseButton.setEnabled(hasTracks);
        previousButton.setEnabled(hasTracks);
        nextButton.setEnabled(hasTracks);
        shuffleButton.setEnabled(hasMultipleTracks);
        repeatButton.setEnabled(hasTracks);

        updateTransportIcons();

        if (playlist == null) {
            nowPlayingView.setText("No playlist selected");
        } else if (currentTrackIndex >= 0 && currentTrackIndex < playlist.tracks.size()) {
            nowPlayingView.setText(playlist.tracks.get(currentTrackIndex).title);
        } else if (playlist.tracks.isEmpty()) {
            nowPlayingView.setText(isLibraryView() ? "No tracks in library" : "No tracks in " + playlist.name);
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
        playlistAdapter.add("None (Library: " + libraryTracks.size() + ")");
        playlistAdapter.addAll(playlistNames());
        selectedPlaylistIndex = clamp(selectedPlaylistIndex, -1, playlists.size() - 1);
        playlistAdapter.notifyDataSetChanged();
        playlistSpinner.setSelection(selectedPlaylistIndex + 1, false);
        updatingPlaylistSpinner = false;
    }

    private void refreshTrackList() {
        if (trackAdapter == null) {
            return;
        }

        trackAdapter.clear();
        visibleTrackIndices.clear();
        Playlist playlist = currentPlaylist();
        if (playlist != null) {
            String query = currentSearchQuery();
            for (int i = 0; i < playlist.tracks.size(); i++) {
                Track track = playlist.tracks.get(i);
                if (trackMatchesSearch(track, query)) {
                    visibleTrackIndices.add(i);
                    trackAdapter.add(formatTrackListItem(i, track));
                }
            }
        }
        trackAdapter.notifyDataSetChanged();
        refreshTrackSelection();
    }

    private void refreshTrackSelection() {
        if (trackListView == null) {
            return;
        }
        trackListView.clearChoices();
        if (trackSelectionMode) {
            for (int i = 0; i < visibleTrackIndices.size(); i++) {
                if (selectedTrackIndices.contains(visibleTrackIndices.get(i))) {
                    trackListView.setItemChecked(i, true);
                }
            }
        } else {
            int visibleIndex = visibleTrackIndices.indexOf(currentTrackIndex);
            if (visibleIndex >= 0) {
                trackListView.setItemChecked(visibleIndex, true);
            }
        }
        if (trackAdapter != null) {
            trackAdapter.notifyDataSetChanged();
        }
    }

    private int visibleTrackIndex(int position) {
        if (position < 0 || position >= visibleTrackIndices.size()) {
            return -1;
        }
        return visibleTrackIndices.get(position);
    }

    private String currentSearchQuery() {
        if (trackSearchInput == null) {
            return "";
        }
        return trackSearchInput.getText().toString().trim().toLowerCase(Locale.US);
    }

    private boolean trackMatchesSearch(Track track, String query) {
        if (query.isEmpty()) {
            return true;
        }
        if (track.title.toLowerCase(Locale.US).contains(query)) {
            return true;
        }
        for (String keyword : track.keywords) {
            if (keyword.contains(query)) {
                return true;
            }
        }
        return false;
    }

    private String formatTrackListItem(int index, Track track) {
        String prefix = index == currentTrackIndex ? "> " : "";
        String details = formatKeywordsForDisplay(track.keywords);
        if (track.startPositionMs > 0) {
            if (!details.isEmpty()) {
                details += "  \u2022  ";
            }
            details += "Start at " + formatTime(track.startPositionMs);
        }
        if (track.stopPositionMs > 0) {
            if (!details.isEmpty()) {
                details += "  \u2022  ";
            }
            details += "Stop at " + formatTime(track.stopPositionMs);
        }
        if (track.fadeInMs > 0) {
            if (!details.isEmpty()) {
                details += "  \u2022  ";
            }
            details += "Fade in " + formatTime(track.fadeInMs);
        }
        if (track.fadeOutMs > 0) {
            if (!details.isEmpty()) {
                details += "  \u2022  ";
            }
            details += "Fade out " + formatTime(track.fadeOutMs);
        }
        if (details.isEmpty()) {
            return prefix + track.title;
        }
        return prefix + track.title + "\n" + details;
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
        selectedPlaylistIndex = prefs.getInt(KEY_SELECTED_PLAYLIST, -1);
        shuffleEnabled = prefs.getBoolean(KEY_SHUFFLE, false);
        repeatMode = parseRepeatMode(prefs.getString(KEY_REPEAT_MODE, RepeatMode.OFF.name()));

        String storedLibrary = prefs.getString(KEY_LIBRARY, null);
        if (storedLibrary != null) {
            try {
                JSONArray libraryArray = new JSONArray(storedLibrary);
                for (int i = 0; i < libraryArray.length(); i++) {
                    JSONObject trackObject = libraryArray.getJSONObject(i);
                    String title = trackObject.optString("title", "Library track " + (i + 1));
                    String uri = trackObject.optString("uri", "");
                    if (!uri.isEmpty() && !containsLibraryTrack(uri)) {
                        libraryTracks.add(new LibraryTrack(
                                title,
                                uri,
                                parseKeywords(trackObject.optJSONArray("keywords"))
                        ));
                    }
                }
            } catch (JSONException ignored) {
                libraryTracks.clear();
            }
        }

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
                                int stopPositionMs = trackObject.has("stopPositionMs")
                                        ? Math.max(0, trackObject.optInt("stopPositionMs", 0))
                                        : Math.max(0, trackObject.optInt("playDurationMs", 0));
                                playlist.tracks.add(new Track(
                                        title,
                                        uri,
                                        parseKeywords(trackObject.optJSONArray("keywords")),
                                        Math.max(0, trackObject.optInt("startPositionMs", 0)),
                                        stopPositionMs,
                                        Math.max(0, trackObject.optLong("originalOrder", j)),
                                        Math.max(0, trackObject.optLong("addedAtMillis", j)),
                                        Math.max(0, trackObject.optInt("fadeInMs", 0)),
                                        Math.max(0, trackObject.optInt("fadeOutMs", 0))
                                ));
                            }
                        }
                    }
                    playlists.add(playlist);
                }
            } catch (JSONException ignored) {
                playlists.clear();
            }
        }

        addMissingPlaylistTracksToLibrary();
        syncLibraryPlaybackPlaylist();
        selectedPlaylistIndex = clamp(selectedPlaylistIndex, -1, playlists.size() - 1);
    }

    private void saveState() {
        JSONArray playlistArray = new JSONArray();
        JSONArray libraryArray = new JSONArray();
        try {
            for (LibraryTrack track : libraryTracks) {
                JSONObject trackObject = new JSONObject();
                trackObject.put("title", track.title);
                trackObject.put("uri", track.uri);
                JSONArray keywordArray = new JSONArray();
                for (String keyword : track.keywords) {
                    keywordArray.put(keyword);
                }
                trackObject.put("keywords", keywordArray);
                libraryArray.put(trackObject);
            }

            for (Playlist playlist : playlists) {
                JSONObject playlistObject = new JSONObject();
                playlistObject.put("name", playlist.name);

                JSONArray trackArray = new JSONArray();
                for (Track track : playlist.tracks) {
                    JSONObject trackObject = new JSONObject();
                    trackObject.put("title", track.title);
                    trackObject.put("uri", track.uri);
                    JSONArray keywordArray = new JSONArray();
                    for (String keyword : track.keywords) {
                        keywordArray.put(keyword);
                    }
                    trackObject.put("keywords", keywordArray);
                    trackObject.put("startPositionMs", track.startPositionMs);
                    trackObject.put("stopPositionMs", track.stopPositionMs);
                    trackObject.put("originalOrder", track.originalOrder);
                    trackObject.put("addedAtMillis", track.addedAtMillis);
                    trackObject.put("fadeInMs", track.fadeInMs);
                    trackObject.put("fadeOutMs", track.fadeOutMs);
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
                .putString(KEY_LIBRARY, libraryArray.toString())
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

    private boolean containsLibraryTrack(String uri) {
        for (LibraryTrack track : libraryTracks) {
            if (track.uri.equals(uri)) {
                return true;
            }
        }
        return false;
    }

    private void addMissingPlaylistTracksToLibrary() {
        for (Playlist playlist : playlists) {
            for (Track track : playlist.tracks) {
                if (!containsLibraryTrack(track.uri)) {
                    libraryTracks.add(new LibraryTrack(track.title, track.uri, track.keywords));
                }
            }
        }
    }

    private void syncLibraryPlaybackPlaylist() {
        libraryPlaybackPlaylist.tracks.clear();
        for (LibraryTrack libraryTrack : libraryTracks) {
            libraryPlaybackPlaylist.tracks.add(new Track(
                    libraryTrack.title,
                    libraryTrack.uri,
                    libraryTrack.keywords
            ));
        }
        if (isLibraryView() && currentTrackIndex >= libraryPlaybackPlaylist.tracks.size()) {
            currentTrackIndex = -1;
        }
    }

    private ArrayList<String> allKnownKeywords() {
        ArrayList<String> keywords = new ArrayList<>();
        for (LibraryTrack track : libraryTracks) {
            for (String keyword : track.keywords) {
                if (!keywords.contains(keyword)) {
                    keywords.add(keyword);
                }
            }
        }
        for (Playlist playlist : playlists) {
            for (Track track : playlist.tracks) {
                for (String keyword : track.keywords) {
                    if (!keywords.contains(keyword)) {
                        keywords.add(keyword);
                    }
                }
            }
        }
        Collections.sort(keywords);
        return keywords;
    }

    private boolean libraryTrackMatchesSearch(LibraryTrack track, String query) {
        if (query.isEmpty() || track.title.toLowerCase(Locale.US).contains(query)) {
            return true;
        }
        for (String keyword : track.keywords) {
            if (keyword.contains(query)) {
                return true;
            }
        }
        return false;
    }

    private String formatLibraryTrackItem(LibraryTrack track) {
        if (track.keywords.isEmpty()) {
            return track.title;
        }
        return track.title + "\n" + formatKeywordsForDisplay(track.keywords);
    }

    private ArrayList<String> parseKeywords(JSONArray keywordArray) {
        ArrayList<String> keywords = new ArrayList<>();
        if (keywordArray == null) {
            return keywords;
        }
        for (int i = 0; i < keywordArray.length(); i++) {
            addNormalizedKeyword(keywords, keywordArray.optString(i, ""));
        }
        return keywords;
    }

    private ArrayList<String> parseKeywords(String value) {
        ArrayList<String> keywords = new ArrayList<>();
        for (String keyword : value.split("[,\\n]")) {
            addNormalizedKeyword(keywords, keyword);
        }
        return keywords;
    }

    private void addKeywordToInput(EditText input, String keyword) {
        ArrayList<String> keywords = parseKeywords(input.getText().toString());
        addNormalizedKeyword(keywords, keyword);
        input.setText(joinKeywords(keywords));
        input.setSelection(input.getText().length());
    }

    private void addNormalizedKeyword(ArrayList<String> keywords, String value) {
        String keyword = normalizeKeyword(value);
        if (!keyword.isEmpty() && !keywords.contains(keyword)) {
            keywords.add(keyword);
        }
    }

    private String normalizeKeyword(String value) {
        return value
                .trim()
                .replaceAll("^#+", "")
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.US);
    }

    private String joinKeywords(List<String> keywords) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < keywords.size(); i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(keywords.get(i));
        }
        return builder.toString();
    }

    private String formatKeywordsForDisplay(List<String> keywords) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < keywords.size(); i++) {
            if (i > 0) {
                builder.append("  ");
            }
            builder.append("#").append(keywords.get(i));
        }
        return builder.toString();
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
        if (isLibraryView()) {
            return libraryPlaybackPlaylist;
        }
        if (selectedPlaylistIndex >= playlists.size()) {
            return null;
        }
        return playlists.get(selectedPlaylistIndex);
    }

    private boolean isLibraryView() {
        return selectedPlaylistIndex < 0;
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

    private int parsePlayDurationMillis(String value) {
        String input = value.trim();
        if (input.isEmpty()) {
            return 0;
        }
        if (!input.matches("\\d+(?::\\d{1,2})?")) {
            return -1;
        }

        try {
            long seconds;
            if (input.contains(":")) {
                String[] parts = input.split(":", -1);
                long minutes = Long.parseLong(parts[0]);
                long remainingSeconds = Long.parseLong(parts[1]);
                if (remainingSeconds >= 60) {
                    return -1;
                }
                seconds = minutes * 60 + remainingSeconds;
            } else {
                seconds = Long.parseLong(input);
            }
            if (seconds <= 0 || seconds > Integer.MAX_VALUE / 1000L) {
                return -1;
            }
            return (int) (seconds * 1000L);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private Track currentTrack() {
        Playlist playlist = currentPlaylist();
        if (playlist == null || currentTrackIndex < 0 || currentTrackIndex >= playlist.tracks.size()) {
            return null;
        }
        return playlist.tracks.get(currentTrackIndex);
    }

    private int stopPositionForTrack(Track track, int sourceDuration) {
        if (track == null || track.stopPositionMs <= 0) {
            return sourceDuration;
        }
        return Math.min(sourceDuration, track.stopPositionMs);
    }

    private int startPositionForTrack(Track track, int stopPosition) {
        if (track == null || track.startPositionMs <= 0) {
            return 0;
        }
        return Math.min(track.startPositionMs, Math.max(0, stopPosition - 1));
    }

    private void setOriginalTrackOrder(Playlist playlist) {
        for (int i = 0; i < playlist.tracks.size(); i++) {
            playlist.tracks.get(i).originalOrder = i;
        }
    }

    private long nextOriginalOrder(Playlist playlist) {
        long nextOrder = 0;
        for (Track track : playlist.tracks) {
            nextOrder = Math.max(nextOrder, track.originalOrder + 1);
        }
        return nextOrder;
    }

    private long nextAddedAtMillis(Playlist playlist) {
        long nextAddedAt = System.currentTimeMillis();
        for (Track track : playlist.tracks) {
            nextAddedAt = Math.max(nextAddedAt, track.addedAtMillis + 1);
        }
        return nextAddedAt;
    }

    private void updateCurrentTrackIndex(Track playingTrack) {
        if (playingTrack != null) {
            Playlist playlist = currentPlaylist();
            if (playlist != null) {
                currentTrackIndex = playlist.tracks.indexOf(playingTrack);
            }
        }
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

    private ImageButton iconButton(int iconResource, String contentDescription) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(iconResource);
        button.setContentDescription(contentDescription);
        button.setColorFilter(getColor(R.color.ink));
        button.setPadding(dp(8), dp(8), dp(8), dp(8));
        button.setMinimumWidth(dp(44));
        button.setMinimumHeight(dp(44));
        return button;
    }

    private void updateTransportIcons() {
        boolean isPlaying = mediaPlayer != null && playerPrepared && mediaPlayer.isPlaying();
        playPauseButton.setImageResource(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
        playPauseButton.setContentDescription(isPlaying ? "Pause" : "Play");

        shuffleButton.setImageResource(R.drawable.ic_shuffle);
        shuffleButton.setContentDescription(shuffleEnabled ? "Shuffle on" : "Shuffle off");
        shuffleButton.setColorFilter(getColor(shuffleEnabled ? R.color.accent : R.color.muted_ink));

        boolean repeatEnabled = repeatMode != RepeatMode.OFF;
        repeatButton.setImageResource(repeatMode == RepeatMode.TRACK
                ? R.drawable.ic_repeat_one
                : R.drawable.ic_repeat);
        repeatButton.setContentDescription(repeatMode.label);
        repeatButton.setColorFilter(getColor(repeatEnabled ? R.color.accent : R.color.muted_ink));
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

    private LinearLayout.LayoutParams wrapIconButtonParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        params.leftMargin = dp(2);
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

    private enum TrackSort {
        NEWEST("Sorted by newest added."),
        OLDEST("Sorted by oldest added."),
        ORIGINAL("Reset to original playlist order.");

        private final String label;

        TrackSort(String label) {
            this.label = label;
        }
    }

    private static final class Playlist {
        private final String name;
        private final ArrayList<Track> tracks = new ArrayList<>();

        private Playlist(String name) {
            this.name = name;
        }
    }

    private static final class LibraryTrack {
        private final String title;
        private final String uri;
        private final ArrayList<String> keywords = new ArrayList<>();

        private LibraryTrack(String title, String uri) {
            this(title, uri, new ArrayList<>());
        }

        private LibraryTrack(String title, String uri, List<String> keywords) {
            this.title = title;
            this.uri = uri;
            this.keywords.addAll(keywords);
        }
    }

    private static final class Track {
        private final String title;
        private final String uri;
        private final ArrayList<String> keywords = new ArrayList<>();
        private int startPositionMs;
        private int stopPositionMs;
        private long originalOrder;
        private long addedAtMillis;
        private int fadeInMs;
        private int fadeOutMs;

        private Track(String title, String uri) {
            this(title, uri, new ArrayList<>(), 0, 0, 0, 0, 0, 0);
        }

        private Track(String title, String uri, List<String> keywords) {
            this(title, uri, keywords, 0, 0, 0, 0, 0, 0);
        }

        private Track(String title, String uri, List<String> keywords, int startPositionMs, int stopPositionMs) {
            this(title, uri, keywords, startPositionMs, stopPositionMs, 0, 0, 0, 0);
        }

        private Track(
                String title,
                String uri,
                List<String> keywords,
                int startPositionMs,
                int stopPositionMs,
                long originalOrder,
                long addedAtMillis,
                int fadeInMs,
                int fadeOutMs
        ) {
            this.title = title;
            this.uri = uri;
            this.keywords.addAll(keywords);
            this.startPositionMs = startPositionMs;
            this.stopPositionMs = stopPositionMs;
            this.originalOrder = originalOrder;
            this.addedAtMillis = addedAtMillis;
            this.fadeInMs = fadeInMs;
            this.fadeOutMs = fadeOutMs;
        }
    }
}
