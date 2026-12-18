package it.studiofamiliare;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Archive extends SQLiteOpenHelper {
    static final ExecutorService IMPORTS = Executors.newSingleThreadExecutor();
    static final int TEXT_LIMIT = 256_000;
    private static final Pattern LINK = Pattern.compile("(?i)(?:https?://|jwpub://|jwlibrary://|www\\.)[^\\s<>\\x22]+");
    private static final String[] COLUMNS = {"id", "title", "body", "media", "created", "starred"};
    private final File mediaFolder;
    private final ContentResolver resolver;

    static final class Media {
        final String filename;
        final boolean video;
        Media(String filename, boolean video) {
            this.filename = filename;
            this.video = video;
        }
    }

    static final class Entry {
        final String id;
        final String title;
        final String body;
        final List<Media> media;
        final long createdTime;
        final boolean starred;
        Entry(Cursor row) {
            id = row.getString(0);
            title = row.getString(1);
            body = row.getString(2);
            media = new ArrayList<>();
            try {
                JSONArray attachments = new JSONArray(row.getString(3));
                for (int i = 0; i < attachments.length(); i++) {
                    JSONArray attachment = attachments.getJSONArray(i);
                    media.add(new Media(attachment.getString(0), attachment.getBoolean(1)));
                }
            } catch (JSONException e) {
                throw new IllegalStateException("Allegati non leggibili", e);
            }
            createdTime = row.getLong(4);
            starred = row.getInt(5) != 0;
        }
    }

    Archive(Context context) {
        super(context.getApplicationContext(), "studio-familiare.db", null, 1);
        mediaFolder = new File(context.getFilesDir(), "materiali");
        resolver = context.getContentResolver();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE materials (id TEXT PRIMARY KEY, title TEXT NOT NULL, body TEXT NOT NULL, "
                + "media TEXT NOT NULL, created INTEGER NOT NULL, starred INTEGER NOT NULL DEFAULT 0)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Versione dell’archivio non supportata");
    }

    List<Entry> list() {
        List<Entry> results = new ArrayList<>();
        try (Cursor rows = getReadableDatabase().query("materials", COLUMNS,
                null, null, null, null, "created DESC, rowid DESC")) {
            while (rows.moveToNext()) results.add(new Entry(rows));
        }
        return results;
    }

    Entry get(String id) {
        try (Cursor rows = getReadableDatabase().query("materials", COLUMNS,
                "id=?", new String[]{id}, null, null, null)) {
            return rows.moveToFirst() ? new Entry(rows) : null;
        }
    }

    String save(String title, String body, List<Uri> uris, String sharedType) throws IOException {
        String id = UUID.randomUUID().toString();
        JSONArray attachments = new JSONArray();
        List<File> copies = new ArrayList<>();
        StringBuilder text = new StringBuilder(body);
        boolean committed = false;
        try {
            for (Uri uri : uris) {
                if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                    throw new IOException("Origine del file non disponibile");
                }
                String type = resolver.getType(uri);
                if (type == null || "application/octet-stream".equals(type)) type = sharedType;
                if (type == null) throw new IOException("Formato non riconosciuto");
                if (type.startsWith("text/") || "application/xhtml+xml".equals(type)) {
                    // A share may provide both a text representation and its backing document.
                    if (body.isEmpty()) appendText(text, uri);
                    continue;
                }
                boolean video = type.startsWith("video/");
                if (!video && !type.startsWith("image/")) {
                    throw new IOException("Puoi salvare immagini, video e testi.");
                }
                if (!mediaFolder.isDirectory() && !mediaFolder.mkdirs()) {
                    throw new IOException("Archivio dei file non disponibile");
                }
                String filename = id + "-" + attachments.length();
                File copy = new File(mediaFolder, filename);
                copies.add(copy);
                try (InputStream input = open(uri); FileOutputStream output = new FileOutputStream(copy)) {
                    byte[] buffer = new byte[64 * 1024];
                    int size;
                    while ((size = input.read(buffer)) != -1) output.write(buffer, 0, size);
                    if (output.getChannel().position() == 0) throw new IOException("Il file è vuoto");
                    output.getFD().sync();
                }
                attachments.put(new JSONArray().put(filename).put(video));
            }

            String content = text.toString().trim();
            if (content.isEmpty() && attachments.length() == 0) {
                throw new IOException("Aggiungi del materiale da salvare.");
            }
            ContentValues values = new ContentValues();
            values.put("id", id);
            values.put("title", title.isEmpty() ? defaultTitle(content, attachments) : title);
            values.put("body", content);
            values.put("media", attachments.toString());
            values.put("created", System.currentTimeMillis());
            getWritableDatabase().insertOrThrow("materials", null, values);
            committed = true;
            return id;
        } finally {
            if (!committed) for (File copy : copies) copy.delete();
        }
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream input = resolver.openInputStream(uri);
        if (input == null) throw new IOException("File non disponibile");
        return input;
    }

    private void appendText(StringBuilder text, Uri uri) throws IOException {
        try (InputStream input = open(uri); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (bytes.size() + count > TEXT_LIMIT * 4) throw new IOException("Il testo è troppo lungo");
                bytes.write(buffer, 0, count);
            }
            String part = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            int separator = text.length() == 0 ? 0 : 2;
            if (text.length() + part.length() + separator > TEXT_LIMIT) {
                throw new IOException("Il testo è troppo lungo");
            }
            if (separator > 0) text.append("\n\n");
            text.append(part);
        }
    }

    private static String defaultTitle(String body, JSONArray media) throws IOException {
        List<Uri> urls = links(body);
        String line = body.split("\\R", 2)[0].trim();
        if (!urls.isEmpty()) {
            Matcher match = LINK.matcher(line);
            if (match.find()) line = line.substring(0, match.start()).trim();
        }
        if (!line.isEmpty()) {
            int length = line.codePointCount(0, line.length());
            return length > 80 ? line.substring(0, line.offsetByCodePoints(0, 77)) + "…" : line;
        }
        if (!urls.isEmpty()) {
            String host = urls.get(0).getHost();
            if (isJw(urls.get(0))) return "Materiale biblico";
            return host == null || host.isEmpty() ? "Link salvato" : host;
        }
        if (media.length() > 1) return "Materiale condiviso";
        try {
            return media.getJSONArray(0).getBoolean(1) ? "Video salvato" : "Immagine salvata";
        } catch (JSONException e) {
            throw new IOException("Materiale non leggibile", e);
        }
    }

    static List<Uri> links(String body) {
        List<Uri> links = new ArrayList<>();
        Matcher matcher = LINK.matcher(body);
        while (matcher.find()) {
            String value = matcher.group().replaceFirst("[.,;!?'»”]+$", "");
            for (String pair : new String[]{"()", "[]", "{}"}) {
                char opening = pair.charAt(0);
                char closing = pair.charAt(1);
                long opens = 0;
                long closes = 0;
                for (int i = 0; i < value.length(); i++) {
                    if (value.charAt(i) == opening) opens++;
                    if (value.charAt(i) == closing) closes++;
                }
                while (closes > opens && !value.isEmpty() && value.charAt(value.length() - 1) == closing) {
                    value = value.substring(0, value.length() - 1);
                    closes--;
                }
            }
            if (value.regionMatches(true, 0, "www.", 0, 4)) value = "https://" + value;
            Uri uri = Uri.parse(value).normalizeScheme();
            if (uri.getHost() != null && !uri.getHost().isEmpty() && !links.contains(uri)) links.add(uri);
        }
        return links;
    }

    static boolean isJw(Uri uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        return "jwpub".equals(scheme) || "jwlibrary".equals(scheme)
                || (host != null && (host.equalsIgnoreCase("jw.org") || host.toLowerCase(Locale.ROOT).endsWith(".jw.org")));
    }

    File file(Media media) {
        return new File(mediaFolder, media.filename);
    }

    void updateTitle(String id, String title) {
        ContentValues update = new ContentValues();
        update.put("title", title);
        getWritableDatabase().update("materials", update, "id=?", new String[]{id});
    }

    void star(Entry entry) {
        ContentValues update = new ContentValues();
        update.put("starred", entry.starred ? 0 : 1);
        getWritableDatabase().update("materials", update, "id=?", new String[]{entry.id});
    }

    void delete(Entry entry) {
        if (getWritableDatabase().delete("materials", "id=?", new String[]{entry.id}) != 0) {
            for (Media media : entry.media) file(media).delete();
        }
    }
}
