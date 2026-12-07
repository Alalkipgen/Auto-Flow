# Built-in Burmese fonts

Pyidaungsu 2.5.3 (Regular, Bold) and Noto Sans Myanmar (Regular, Bold; SIL Open Font License 1.1, see
`NotoSansMyanmar-OFL.txt`). They are stored as base64 text (`*.ttf.b64`) so they can be committed like any other
file; the `decodeBuiltInFonts` task in `app-android` / `app-desktop` turns them back into `.ttf` files at build time
(Android: assets `fonts/`, desktop: resources `/config/fonts/`).

To add or replace a font: `base64 -w 76 Font.ttf > fonts/Font.ttf.b64` and list it in `BuiltInFonts.FILES`.

The text is wrapped at 76 characters, so decode it with a decoder that skips line breaks (`base64 -d`, Java's MIME
decoder as `decodeBuiltInFonts` does), not a strict one. To check a file: `base64 -d fonts/Font.ttf.b64 | head -c 4 | od -An -tx1`
shows `00 01 00 00` for a TrueType font. The build fails when `fonts/` has no `*.ttf.b64` or a file does not decode to one.
