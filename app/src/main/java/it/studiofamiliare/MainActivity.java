package it.studiofamiliare;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.URLSpan;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.MediaController;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PAPER = Color.rgb(247, 246, 240);
    private static final int WHITE = Color.WHITE;
    private static final int FOREST = Color.rgb(18, 60, 54);
    private static final int INK = Color.rgb(25, 45, 40);
    private static final int MUTED = Color.rgb(78, 99, 91);
    private static final int MINT = Color.rgb(226, 238, 230);
    private static final int GOLD = Color.rgb(255, 227, 177);
    private static final int BORDER = Color.rgb(218, 227, 218);
    private static final int PICK_MEDIA = 11;
    private static final String JW_LIBRARY = "org.jw.jwlibrary.mobile";
    private static final ExecutorService IMAGES = Executors.newFixedThreadPool(2);

    private Archive archive;
    private LinearLayout root;
    private ArrayList<Uri> draftUris;
    private String draftType;
    private EditText titleInput;
    private EditText bodyInput;
    private boolean fromShare;
    private boolean saving;
    private String detailId;
    private String search = "";
    private boolean onlyStars;
    private List<Archive.Entry> entries = new ArrayList<>();
    private final List<Archive.Entry> visibleEntries = new ArrayList<>();
    private EntryAdapter adapter;
    private TextView counter;
    private TextView empty;
    private ListView list;
    private int firstVisible;
    private int scrollOffset;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        archive = new Archive(this);
        if (state != null) {
            search = state.getString("search", "");
            onlyStars = state.getBoolean("stars");
            firstVisible = state.getInt("first");
            scrollOffset = state.getInt("offset");
            if (state.getBoolean("draft")) {
                fromShare = state.getBoolean("share");
                showDraft(state.getString("title", ""), state.getString("body", ""),
                        state.getParcelableArrayList("uris"), state.getString("mime"));
                return;
            }
            String savedDetail = state.getString("detail");
            if (savedDetail != null && archive.get(savedDetail) != null) {
                showDetail(savedDetail);
                return;
            }
        }
        try {
            if (isShare(getIntent())) {
                receiveShare(getIntent());
                return;
            }
        } catch (RuntimeException badShare) {
            toast("Il materiale condiviso non è leggibile.");
        }
        showList();
    }

    private static boolean isShare(Intent intent) {
        return Intent.ACTION_SEND.equals(intent.getAction()) || Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        rememberScroll();
        super.onSaveInstanceState(state);
        state.putString("search", search);
        state.putBoolean("stars", onlyStars);
        state.putInt("first", firstVisible);
        state.putInt("offset", scrollOffset);
        state.putString("detail", detailId);
        if (draftUris != null) {
            state.putBoolean("draft", true);
            state.putBoolean("share", fromShare);
            state.putString("title", titleInput.getText().toString());
            state.putString("body", bodyInput.getText().toString());
            state.putString("mime", draftType);
            state.putParcelableArrayList("uris", draftUris);
        }
    }

    private void receiveShare(Intent intent) {
        LinkedHashSet<Uri> uris = new LinkedHashSet<>();
        ArrayList<CharSequence> texts = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (streams != null) uris.addAll(streams);
            ArrayList<CharSequence> parts = intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT);
            if (parts != null) texts.addAll(parts);
        } else {
            Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream != null) uris.add(stream);
            CharSequence body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (body != null) texts.add(body);
        }
        collectClip(intent.getClipData(), uris, texts);
        uris.remove(null);
        List<Uri> remote = new ArrayList<>();
        for (Uri uri : uris) if (isLink(uri)) remote.add(uri);
        uris.removeAll(remote);
        String body = joinTexts(texts);
        String html = intent.getStringExtra(Intent.EXTRA_HTML_TEXT);
        if (html != null) {
            Spanned formatted = android.text.Html.fromHtml(html);
            if (body.isEmpty()) body = formatted.toString().trim();
            for (URLSpan span : formatted.getSpans(0, formatted.length(), URLSpan.class)) {
                Uri link = Uri.parse(span.getURL());
                if (isLink(link)) remote.add(link);
            }
        }
        if (intent.getData() != null && isLink(intent.getData())) remote.add(intent.getData());
        LinkedHashSet<Uri> existingLinks = new LinkedHashSet<>(Archive.links(body));
        StringBuilder sharedText = new StringBuilder(body);
        for (Uri link : remote) {
            if (!existingLinks.add(link.normalizeScheme())) continue;
            if (sharedText.length() > 0) sharedText.append("\n\n");
            sharedText.append(link);
        }
        body = sharedText.toString();
        String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
        if (body.isEmpty() && uris.isEmpty() && !TextUtils.isEmpty(subject)) body = subject;
        if (body.isEmpty() && uris.isEmpty()) {
            toast("La condivisione non contiene materiale da salvare.");
            showList();
            return;
        }
        if (body.length() > Archive.TEXT_LIMIT) {
            toast("Il testo condiviso è troppo lungo per essere salvato.");
            showList();
            return;
        }
        fromShare = true;
        showDraft(subject == null ? "" : subject, body, new ArrayList<>(uris), intent.getType());
    }

    private static boolean isLink(Uri uri) {
        String scheme = uri.normalizeScheme().getScheme();
        return "https".equals(scheme) || "http".equals(scheme)
                || "jwpub".equals(scheme) || "jwlibrary".equals(scheme);
    }

    private static void collectClip(ClipData clip, LinkedHashSet<Uri> uris, List<CharSequence> texts) {
        if (clip == null) return;
        for (int i = 0; i < clip.getItemCount(); i++) {
            ClipData.Item item = clip.getItemAt(i);
            if (item.getUri() != null) uris.add(item.getUri());
            if (item.getText() != null) texts.add(item.getText());
        }
    }

    private static String joinTexts(List<CharSequence> items) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (CharSequence text : items) {
            if (text != null && !text.toString().trim().isEmpty()) unique.add(text.toString().trim());
        }
        return TextUtils.join("\n\n", unique);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (saving) return;
        if (draftUris != null) {
            hideKeyboard();
            if (fromShare) finish();
            else showList();
        } else if (detailId != null) {
            showList();
        } else {
            super.onBackPressed();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (adapter != null && draftUris == null && detailId == null) {
            entries = archive.list();
            filter();
        }
    }

    private void screen() {
        root = column();
        root.setBackgroundColor(PAPER);
        root.setFocusableInTouchMode(true);
        setContentView(root);
    }

    private void showList() {
        draftUris = null;
        detailId = null;
        entries = archive.list();
        screen();

        LinearLayout banner = column();
        banner.setBackgroundColor(FOREST);
        banner.setPadding(dp(20), dp(14), dp(20), dp(16));
        root.addView(banner);

        LinearLayout mainRow = row();
        mainRow.setGravity(Gravity.CENTER_VERTICAL);
        banner.addView(mainRow);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.book);
        mainRow.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView heading = label("Studio Familiare", 28, WHITE, true);
        heading.setTypeface(Typeface.create("serif", Typeface.BOLD));
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams headingWidth = new LinearLayout.LayoutParams(0, -2, 1);
        headingWidth.leftMargin = dp(8);
        mainRow.addView(heading, headingWidth);

        TextView add = action("+", GOLD, FOREST, () -> {
            rememberScroll();
            hideKeyboard();
            new AlertDialog.Builder(this).setTitle("Aggiungi materiale")
                    .setItems(new String[]{"Scrivi o incolla testo o link", "Importa foto, screenshot o video"}, (dialog, selected) -> {
                        if (selected == 0) showDraft("", "", new ArrayList<>(), null);
                        else pickMedia();
                    }).show();
        });
        add.setContentDescription("Aggiungi materiale");
        add.setTextSize(25);
        mainRow.addView(add, new LinearLayout.LayoutParams(dp(54), dp(48)));

        EditText query = input("Cerca nei materiali", false);
        query.setSingleLine(true);
        query.setText(search);
        LinearLayout.LayoutParams searchLayout = new LinearLayout.LayoutParams(-1, dp(50));
        searchLayout.topMargin = dp(14);
        banner.addView(query, searchLayout);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((view, id, event) -> {
            hideKeyboard();
            query.clearFocus();
            return true;
        });

        LinearLayout tools = row();
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(20), dp(12), dp(20), dp(9));
        root.addView(tools);
        TextView all = action("Tutti", onlyStars ? MINT : FOREST, onlyStars ? FOREST : WHITE, () -> setFilter(false));
        tools.addView(all);
        TextView stars = action("Preferiti", onlyStars ? FOREST : MINT, onlyStars ? WHITE : FOREST, () -> setFilter(true));
        LinearLayout.LayoutParams starLayout = new LinearLayout.LayoutParams(-2, -2);
        starLayout.leftMargin = dp(8);
        tools.addView(stars, starLayout);
        counter = label("", 13, MUTED, false);
        counter.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        tools.addView(counter, new LinearLayout.LayoutParams(0, -2, 1));

        list = new ListView(this);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(dp(20), dp(2), dp(20), dp(16));
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setVerticalScrollBarEnabled(false);
        adapter = new EntryAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, index, id) -> {
            rememberScroll();
            hideKeyboard();
            openEntry(visibleEntries.get(index));
        });
        list.setOnItemLongClickListener((parent, view, index, id) -> {
            showMenu(view, visibleEntries.get(index));
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        empty = label("", 17, MUTED, false);
        empty.setPadding(dp(30), dp(24), dp(30), dp(24));
        empty.setGravity(Gravity.CENTER);
        root.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setEmptyView(empty);

        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                search = value.toString();
                filter();
                list.setSelection(0);
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        filter();
        list.setSelectionFromTop(firstVisible, scrollOffset);
    }

    private void setFilter(boolean stars) {
        if (stars == onlyStars) return;
        onlyStars = stars;
        firstVisible = 0;
        scrollOffset = 0;
        hideKeyboard();
        showList();
    }

    private void filter() {
        visibleEntries.clear();
        String key = search.trim().toLowerCase(Locale.ITALIAN);
        for (Archive.Entry entry : entries) {
            if (onlyStars && !entry.starred) continue;
            if (entry.title.toLowerCase(Locale.ITALIAN).contains(key)
                    || entry.body.toLowerCase(Locale.ITALIAN).contains(key)) visibleEntries.add(entry);
        }
        int count = visibleEntries.size();
        counter.setText(count == 1 ? "1 materiale" : count + " materiali");
        if (!key.isEmpty()) empty.setText(R.string.no_results);
        else if (onlyStars) empty.setText(R.string.no_favorites);
        else empty.setText(R.string.no_materials);
        adapter.notifyDataSetChanged();
    }

    private void rememberScroll() {
        if (list == null || detailId != null || draftUris != null || list.getChildCount() == 0) return;
        firstVisible = list.getFirstVisiblePosition();
        scrollOffset = list.getChildAt(0).getTop() - list.getPaddingTop();
    }

    private void pickMedia() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("*/*");
        picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(picker, PICK_MEDIA);
        } catch (ActivityNotFoundException e) {
            toast("Apri la Galleria e usa Condividi → Studio Familiare.");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_MEDIA || resultCode != RESULT_OK || data == null) return;
        LinkedHashSet<Uri> items = new LinkedHashSet<>();
        if (data.getData() != null) items.add(data.getData());
        collectClip(data.getClipData(), items, new ArrayList<>());
        if (items.isEmpty()) return;
        fromShare = false;
        showDraft("", "", new ArrayList<>(items), data.getType());
    }

    private void showDraft(String title, String body, ArrayList<Uri> uris, String mime) {
        draftUris = uris == null ? new ArrayList<>() : uris;
        draftType = mime;
        detailId = null;
        screen();
        bar("Aggiungi materiale", this::onBackPressed);
        LinearLayout content = scrollContent();

        content.addView(label("Titolo personalizzato", 16, INK, true));
        titleInput = input("Per esempio, La pazienza in famiglia", false);
        titleInput.setSingleLine(true);
        titleInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(160)});
        titleInput.setText(title);
        append(content, titleInput, 7);

        append(content, label("Testo o link", 16, INK, true), 20);
        bodyInput = input("Scrivi o incolla qui", true);
        bodyInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(Archive.TEXT_LIMIT)});
        bodyInput.setText(body);
        append(content, bodyInput, 7);

        if (!draftUris.isEmpty()) {
            int count = draftUris.size();
            append(content, label(count == 1 ? "1 allegato da salvare" : count + " allegati da salvare", 15, MUTED, true), 14);
        }
        TextView message = label("", 14, Color.rgb(134, 43, 42), false);
        message.setVisibility(View.GONE);
        append(content, message, 14);
        LinearLayout footer = column();
        footer.setPadding(dp(20), dp(8), dp(20), dp(14));
        root.addView(footer);
        TextView save = action("Salva nella lista", FOREST, WHITE, () -> {});
        footer.addView(save);
        save.setOnClickListener(v -> saveDraft(save, message));
        root.requestFocus();
    }

    private void saveDraft(TextView save, TextView message) {
        if (saving) return;
        String body = bodyInput.getText().toString().trim();
        if (body.isEmpty() && draftUris.isEmpty()) {
            message.setText(R.string.empty_draft);
            message.setVisibility(View.VISIBLE);
            bodyInput.requestFocus();
            return;
        }
        String title = titleInput.getText().toString().trim();
        List<Uri> files = new ArrayList<>(draftUris);
        String mime = draftType;
        hideKeyboard();
        message.setVisibility(View.GONE);
        saving = true;
        titleInput.setEnabled(false);
        bodyInput.setEnabled(false);
        save.setEnabled(false);
        save.setText(R.string.saving);
        Archive.IMPORTS.execute(() -> {
            try {
                archive.save(title, body, files, mime);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    saving = false;
                    fromShare = false;
                    search = "";
                    onlyStars = false;
                    firstVisible = 0;
                    scrollOffset = 0;
                    setIntent(new Intent(this, MainActivity.class));
                    showList();
                    toast("Materiale salvato");
                });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    saving = false;
                    titleInput.setEnabled(true);
                    bodyInput.setEnabled(true);
                    save.setEnabled(true);
                    save.setText(R.string.save);
                    message.setText(R.string.save_error);
                    message.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private void showDetail(String id) {
        Archive.Entry entry = archive.get(id);
        if (entry == null) {
            showList();
            return;
        }
        draftUris = null;
        detailId = id;
        screen();
        LinearLayout bar = bar("Materiale", this::showList);
        TextView more = action("⋮", FOREST, WHITE, () -> {});
        more.setContentDescription("Opzioni del materiale");
        more.setTextSize(26);
        bar.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        more.setOnClickListener(view -> showMenu(view, entry));

        LinearLayout content = scrollContent();
        TextView heading = label(entry.title, 30, INK, true);
        heading.setTypeface(Typeface.create("serif", Typeface.BOLD));
        content.addView(heading);
        append(content, label(date(entry) + (entry.starred ? "  ·  Preferito" : ""), 14, MUTED, false), 6);

        List<Uri> links = Archive.links(entry.body);
        for (Uri link : links) {
            String host = link.getHost();
            String description;
            if (Archive.isJw(link)) description = "Apri materiale JW";
            else description = "Apri su " + host;
            TextView open = action(description + "  ↗", MINT, FOREST, () -> openLink(link));
            if (links.size() > 1) {
                TextView address = label(link.toString(), 13, MUTED, false);
                address.setMaxLines(2);
                address.setEllipsize(TextUtils.TruncateAt.END);
                address.setTextIsSelectable(true);
                append(content, open, 12);
                append(content, address, 4);
            } else {
                append(content, open, 14);
            }
        }
        if (!entry.body.isEmpty()) {
            TextView body = label(entry.body, 17, INK, false);
            body.setTextIsSelectable(true);
            body.setLineSpacing(dp(4), 1.05f);
            body.setPadding(dp(16), dp(15), dp(16), dp(15));
            body.setBackground(surface(WHITE, 14, BORDER));
            append(content, body, 15);
        }

        for (Archive.Media media : entry.media) {
            File file = archive.file(media);
            if (media.video) {
                append(content, action("▶  Riproduci video", FOREST, WHITE, () -> openVideo(file)), 12);
            } else {
                ImageView preview = new ImageView(this);
                preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
                preview.setAdjustViewBounds(true);
                preview.setMaxHeight(dp(380));
                preview.setMinimumHeight(dp(100));
                preview.setBackground(ripple(MINT, 14));
                preview.setContentDescription("Apri immagine a schermo intero");
                preview.setOnClickListener(v -> openImage(file));
                append(content, preview, 12);
                loadImage(file, preview, 950);
            }
        }
    }

    private void openEntry(Archive.Entry entry) {
        List<Uri> links = Archive.links(entry.body);
        if (entry.media.isEmpty() && links.size() == 1) {
            openLink(links.get(0));
        } else if (entry.media.size() == 1 && entry.media.get(0).video && entry.body.isEmpty()) {
            openVideo(archive.file(entry.media.get(0)));
        } else {
            showDetail(entry.id);
        }
    }

    private void openLink(Uri uri) {
        boolean web = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        if (Archive.isJw(uri)) {
            try {
                startActivity(new Intent(intent).setPackage(JW_LIBRARY));
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // JW Library handles its supported links; web links can also open normally.
            }
        }
        if (web) {
            try {
                startActivity(intent);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                toast("Nessuna app disponibile per aprire il link.");
                return;
            }
        }
        toast("Questo collegamento richiede JW Library.");
    }

    private void openImage(File file) {
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        LinearLayout frame = column();
        frame.setBackgroundColor(Color.BLACK);
        TextView close = action("Chiudi", FOREST, WHITE, dialog::dismiss);
        frame.addView(close);
        ZoomImage image = new ZoomImage(this);
        image.setContentDescription("Immagine. Tocca o pizzica per ingrandire.");
        frame.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
        dialog.setContentView(frame);
        dialog.show();
        loadImage(file, image, 2300);
    }

    private void loadImage(File file, ImageView view, int maxSize) {
        IMAGES.execute(() -> {
            Bitmap bitmap = null;
            try {
                if (Build.VERSION.SDK_INT >= 28) {
                    bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, source) -> {
                        int width = info.getSize().getWidth();
                        int height = info.getSize().getHeight();
                        float scale = Math.min(1f, (float) maxSize / Math.max(width, height));
                        decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                    });
                } else {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(file.getPath(), options);
                    options.inSampleSize = 1;
                    while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > maxSize) {
                        options.inSampleSize *= 2;
                    }
                    options.inJustDecodeBounds = false;
                    bitmap = BitmapFactory.decodeFile(file.getPath(), options);
                }
            } catch (IOException | RuntimeException ignored) {
                // A failed preview stays actionable and reports the error when opened.
            }
            Bitmap decoded = bitmap;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (decoded != null) view.setImageBitmap(decoded);
                else if (view instanceof ZoomImage) toast("Impossibile visualizzare l’immagine.");
            });
        });
    }

    private void openVideo(File file) {
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        LinearLayout frame = column();
        frame.setBackgroundColor(Color.BLACK);
        frame.addView(action("Chiudi", FOREST, WHITE, dialog::dismiss));
        android.widget.FrameLayout videoFrame = new android.widget.FrameLayout(this);
        frame.addView(videoFrame, new LinearLayout.LayoutParams(-1, 0, 1));
        VideoView video = new VideoView(this);
        videoFrame.addView(video, new android.widget.FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        MediaController controls = new MediaController(this);
        video.setMediaController(controls);
        video.setOnErrorListener((player, code, extra) -> {
            toast("Impossibile riprodurre questo video.");
            dialog.dismiss();
            return true;
        });
        dialog.setOnDismissListener(d -> {
            controls.hide();
            video.stopPlayback();
        });
        dialog.setContentView(frame);
        dialog.show();
        video.setVideoPath(file.getAbsolutePath());
        video.start();
    }

    private void showMenu(View anchor, Archive.Entry entry) {
        PopupMenu menu = new PopupMenu(this, anchor);
        if (detailId == null) menu.getMenu().add(0, 4, 0, "Apri dettagli");
        menu.getMenu().add(0, 1, 1, "Modifica titolo");
        menu.getMenu().add(0, 2, 2, entry.starred ? "Togli dai preferiti" : "Metti nei preferiti");
        menu.getMenu().add(0, 3, 3, "Elimina dalla lista");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    rename(entry);
                    return true;
                case 2:
                    archive.star(entry);
                    refreshEntry(entry.id);
                    return true;
                case 4:
                    rememberScroll();
                    showDetail(entry.id);
                    return true;
                case 3:
                    new AlertDialog.Builder(this).setTitle("Eliminare il materiale?")
                            .setMessage(entry.title)
                            .setNegativeButton("Annulla", null)
                            .setPositiveButton("Elimina", (dialog, which) -> {
                                rememberScroll();
                                archive.delete(entry);
                                showList();
                                toast("Materiale eliminato");
                            }).show();
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    private void refreshEntry(String id) {
        if (detailId != null) showDetail(id);
        else {
            entries = archive.list();
            filter();
        }
    }

    private void rename(Archive.Entry entry) {
        EditText edit = input("Titolo personalizzato", false);
        edit.setSingleLine(true);
        edit.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(160)});
        edit.setText(entry.title);
        edit.selectAll();
        LinearLayout container = column();
        container.setPadding(dp(22), dp(8), dp(22), 0);
        container.addView(edit);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Modifica titolo").setView(container)
                .setNegativeButton("Annulla", null).setPositiveButton("Salva", null).create();
        dialog.show();
        edit.requestFocus();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String title = edit.getText().toString().trim();
            if (title.isEmpty()) {
                edit.setError("Inserisci un titolo");
                return;
            }
            archive.updateTitle(entry.id, title);
            dialog.dismiss();
            refreshEntry(entry.id);
        });
    }

    private String date(Archive.Entry entry) {
        return DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.ITALIAN).format(new Date(entry.createdTime));
    }

    private String type(Archive.Entry entry) {
        if (!entry.media.isEmpty()) {
            if (entry.media.size() > 1) return entry.media.size() + " allegati";
            return entry.media.get(0).video ? "Video" : "Immagine";
        }
        List<Uri> links = Archive.links(entry.body);
        if (links.isEmpty()) return "Testo";
        return Archive.isJw(links.get(0)) ? "Materiale JW" : "Link";
    }

    private final class EntryAdapter extends BaseAdapter {
        @Override public int getCount() { return visibleEntries.size(); }
        @Override public Archive.Entry getItem(int position) { return visibleEntries.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            EntryRow view = recycled instanceof EntryRow ? (EntryRow) recycled : new EntryRow();
            view.bind(getItem(position));
            return view;
        }
    }

    private final class EntryRow extends LinearLayout {
        private final TextView symbol;
        private final TextView title;
        private final TextView meta;
        private final TextView snippet;
        private final TextView more;

        EntryRow() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setPadding(0, 0, 0, dp(10));
            LinearLayout card = row();
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(11), dp(5), dp(11));
            card.setBackground(ripple(WHITE, 16));
            addView(card, new LinearLayout.LayoutParams(-1, -2));

            symbol = label("", 22, FOREST, true);
            symbol.setGravity(Gravity.CENTER);
            card.addView(symbol, new LinearLayout.LayoutParams(dp(44), dp(44)));

            LinearLayout lines = column();
            LinearLayout.LayoutParams lineWidth = new LinearLayout.LayoutParams(0, -2, 1);
            lineWidth.leftMargin = dp(12);
            card.addView(lines, lineWidth);
            title = label("", 17, INK, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            lines.addView(title);
            meta = label("", 12, MUTED, false);
            append(lines, meta, 3);
            snippet = label("", 13, MUTED, false);
            snippet.setMaxLines(1);
            snippet.setEllipsize(TextUtils.TruncateAt.END);
            append(lines, snippet, 4);
            more = action("⋮", WHITE, FOREST, () -> {});
            more.setTextSize(23);
            more.setPadding(0, 0, 0, 0);
            more.setFocusable(false);
            card.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }

        void bind(Archive.Entry entry) {
            String type = type(entry);
            switch (type) {
                case "Link": symbol.setText("↗"); break;
                case "Video": symbol.setText("▶"); break;
                case "Materiale JW": symbol.setText("◇"); break;
                case "Testo": symbol.setText("≡"); break;
                default: symbol.setText("▧"); break;
            }
            symbol.setBackground(surface(entry.starred ? GOLD : MINT, 13, 0));
            title.setText(entry.title);
            meta.setText(getString(entry.starred ? R.string.entry_details_starred : R.string.entry_details, type, date(entry)));
            String description = entry.body.replace('\n', ' ').trim();
            snippet.setText(description);
            snippet.setVisibility(description.isEmpty() || description.equals(entry.title) ? GONE : VISIBLE);
            more.setContentDescription("Opzioni di " + entry.title);
            more.setOnClickListener(view -> showMenu(view, entry));
        }
    }

    private LinearLayout bar(String title, Runnable back) {
        LinearLayout bar = row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(9), dp(8), dp(9), dp(8));
        bar.setBackgroundColor(FOREST);
        root.addView(bar);
        TextView arrow = action("‹", FOREST, WHITE, back);
        arrow.setContentDescription("Indietro");
        arrow.setTextSize(30);
        arrow.setPadding(0, 0, 0, 0);
        bar.addView(arrow, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView heading = label(title, 21, WHITE, true);
        bar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        return bar;
    }

    private LinearLayout scrollContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = column();
        content.setPadding(dp(20), dp(18), dp(20), dp(22));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        return content;
    }

    private EditText input(String hint, boolean multiline) {
        EditText field = new EditText(this);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setHint(hint);
        field.setPadding(dp(13), dp(10), dp(13), dp(10));
        field.setBackground(surface(WHITE, 12, BORDER));
        field.setMinHeight(dp(48));
        if (multiline) {
            field.setMinLines(4);
            field.setMaxLines(9);
            field.setGravity(Gravity.TOP | Gravity.START);
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        }
        return field;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        return new LinearLayout(this);
    }

    private void append(LinearLayout layout, View view, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        layout.addView(view, params);
    }

    private TextView label(String value, int sp, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(sp);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    private TextView action(String value, int fill, int textColor, Runnable run) {
        TextView button = label(value, 15, textColor, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(14), 0, dp(14), 0);
        button.setBackground(ripple(fill, 13));
        button.setOnClickListener(view -> run.run());
        button.setFocusable(true);
        return button;
    }

    private GradientDrawable surface(int fill, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private RippleDrawable ripple(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x28246454), surface(fill, radius, 0), null);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            InputMethodManager keyboard = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            keyboard.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
