# Personal library

## One source at a time

Open **Settings → Display & Gallery → Wallpaper source**. Select Cinema, Art or NASA. Home and the automatic slideshow stay on that source until you change it. Use **Browse** for a grid of that source, or **Saved** for favorites from any source. Fast Forward and Rewind change the current image.

**Gallery preferences** controls downloads. Pick daily, weekly or manual checks. Batches default to 24 images for Cinema and 12 for Art or NASA. You can also choose one, three or five images. Daily updates and Art of the Day follow Toronto time. A partial batch resumes from the count already received that day. **Check for images now** starts a manual request. Selecting a source without any local images requests a first batch.

The TV checks only the selected source while QP-OS is active. It catches up when you return. Successful downloads queue for the next change. Failures leave the current image in place and retry at most hourly. Availability depends on the provider.

- **Cinema** uses a personal TMDB connection to fetch a Canadian now-playing backdrop at least 1920 × 1080, close to 16∶9. Imported stills remain available.
- **Art** selects a public-domain painting from The Met. Today can still feature a local painting while another source is selected.
- **NASA** includes 12 photographs taken from the International Space Station. The TV searches NASA's Image and Video Library for additional wide Earth photographs and checks the downloaded dimensions. All wallpapers are still images.

The launcher retains up to 24 unsaved Cinema backdrops and 12 each for Art and NASA. Related results have separate limits of 12 posters (64 MiB) and 12 artworks (32 MiB). Favorites and personal imports are exempt. No Mac is needed for daily updates.

Press **Menu** on a full-screen wallpaper to hide it from rotation or switch to saved images only. Restore hidden images under **Gallery preferences**. Saved-only mode pauses automatic wallpaper downloads. **System & privacy → Storage & backup** can clear managed downloads and create a settings backup in app-private storage. Uninstalling the app also removes this backup.

## Optional museum imports

The Mac utility can still group images on its local review sheet. It sends verified art to the TV without publishing mood categories.

For optional batch curation on a Mac, use Python 3 with Pillow. The dry run needs no TV or TMDB token.

```sh
python3 -m venv .venv
source .venv/bin/activate
python -m pip install Pillow
python art.py --dry-run
python art.py --offline --films
python art.py --offline --sync   # needs the debug build, see below
```

The first command after installation searches The Met and the Art Institute of Chicago for Sublime, Stillness and Nostalgia. Use `--moods winter solitude` for other searches. The second imports existing local film stills from the selected TV for review. The last publishes from the cache over ADB. Omit `--films` if you only want art. Each online run advances the search by up to five candidates per museum and query. Unavailable or unverified images are skipped.

Open `.art/review.html` locally. Copy an image ID and edit `.art/overrides.json` using the format below. Keep this folder private. Rebuild with `python art.py --offline` to preview changes before syncing.

```json
{
  "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef": {
    "include": ["nostalgia"],
    "exclude": ["winter"]
  }
}
```

Use `--config path/to/rules.json` to replace [the example rules](moods.example.json). Queries only discover candidates. Terms match whole words or phrases in a title or at least two metadata fields. Exclusions block automatic matches. Explicit decisions take precedence. Confirmed images follow the order of their IDs in the overrides file. Review-only moods and individual film stills require explicit inclusion. Visual cues are review notes. There is no automated visual classification. Groups below the minimum size or work count stay on the review sheet. Curated metadata and images are personal local data and are excluded from the source distribution.

## More from a film or artist

Press Up from Home to open the current wallpaper, or open an image from Browse. Hold Select or press Up and select the stacked pictures beside the heart. A spinner marks the lookup. Moving on or leaving the app dismisses it. Late results can be reused without reopening the viewer. Left and Right move within the results. Back returns to the original. Select toggles the heart.

For art, QP-OS checks local credits first. If fewer than three other works match, it searches The Met for public-domain images with matching artist credits. It skips qualified attributions such as “in the manner of”. Availability varies by artist.

For films, the TV uses the movie ID to select up to three posters from [TMDB](https://developer.themoviedb.org/reference/movie-images). It prioritizes the primary poster, then English or original-language alternatives with at least five votes and an average of 5.5 or above. Enter a personal **API Read Access Token** under **Settings → Today → TMDB**. You can remove it there at any time. The TV checks the token with TMDB before saving it. Downloaded images stay on the TV for offline browsing. The viewer verifies the downloaded dimensions. Posters must be near 2∶3 and at least 2000 × 3000. Old favorites stay in Saved. Some movies may have no qualifying poster.

Gallery shuffles the local rotation without replacement and saves progress across restarts. Each slide lasts a minute by default. Left retraces recent choices and Right moves forward. Each source keeps its own shuffle history.

For hidden input on the Mac, run `python3 pair.py --serial YOUR_TV_SERIAL` with OpenSSL 3 installed. The tool requests a public key from the selected app and encrypts the token before invoking ADB. The TV stores the ciphertext and keeps the private key in Android Keystore. The movie sync utility operates separately. Keep debugging access limited to trusted devices.

## Personal film library

Edit `movies.json` to choose the titles. Run `python3 sync.py` on the Mac and enter a TMDB API Read Access Token at the hidden prompt. The optional `--clipboard` switch reads the macOS clipboard once. The Mac downloads stills and copies them to the app's private files over ADB. The APK contains neither the token nor the movie stills.

These tools read and write the app's private files through `run-as`, which only works with the debug build. Install it first and return to the release build afterwards. Your settings and library carry over both ways.

```sh
bash build.sh debug && bash install.sh debug
python3 sync.py
python3 export.py collection.jsonl
python3 research.py collection.jsonl summary
bash build.sh && bash install.sh   # back to the release build
```

Export produces a transaction-consistent JSONL snapshot with schema and field records. The exporter checks debug access before creating the snapshot and verifies the schema and SHA-256 before replacing the local file. The optional `compare` command requires NumPy and macOS Swift/Vision. `restore-saved` can restore missing images when their original TMDB paths are recorded. Older sync catalogs may lack that field.
