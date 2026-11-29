package io.github.alalkipgen.autoflow.media.audio

/**
 * ffmpeg's muxer for an audio-only `.m4a` (D-125): `ipod` is the mp4 muxer with the `M4A ` brand, so phones, players
 * and file pickers see sound (`audio/mp4`). `-f mp4` wrote the `isom` brand of a video file, so some phones listed a
 * saved m4a in their video player and pickers did not offer it as a song. Videos keep `-f mp4`.
 */
const val M4A_MUXER = "ipod"
