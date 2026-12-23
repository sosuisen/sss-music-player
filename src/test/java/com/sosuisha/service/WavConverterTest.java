package com.sosuisha.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

class WavConverterTest {
    @Test
    @DisplayName("m4aを、同じ周波数とチャンネル数の16bitのPCMのWAVに変換する")
    void converts_an_m4a_to_a_16_bit_pcm_wav_with_the_same_rate_and_channels()
        throws Exception {
        // tagged.m4a is 1 second of AAC-LC, 44100Hz, stereo.
        var wav = new WavConverter().toWav(Path.of("src/test/resources/id3/tagged.m4a"));

        var file = AudioSystem.getAudioFileFormat(wav.toFile());
        var format = file.getFormat();
        assertAll(
            () -> assertEquals(AudioFileFormat.Type.WAVE, file.getType()),
            () -> assertEquals(AudioFormat.Encoding.PCM_SIGNED, format.getEncoding()),
            () -> assertEquals(16, format.getSampleSizeInBits()),
            () -> assertEquals(44100f, format.getSampleRate()),
            () -> assertEquals(2, format.getChannels()),
            // The AAC encoder adds a little silence, so the length is not
            // exactly 44100 frames.
            () -> assertTrue(file.getFrameLength() >= 44100, "frames: " + file.getFrameLength())
        );
    }

    @Test
    @DisplayName("曲の情報（moov）がないm4aの変換は、IOExceptionで失敗する")
    void converting_an_m4a_without_the_movie_box_fails_with_an_io_exception() throws Exception {
        var folder = Files.createTempDirectory(
            Files.createDirectories(Path.of("target/wav-test")), "no-moov"
        );
        var bytes = Files.readAllBytes(Path.of("src/test/resources/id3/tagged.m4a"));
        var moov = new String(bytes, StandardCharsets.ISO_8859_1).indexOf("moov");
        // Readers skip a box of the type "free".
        System.arraycopy("free".getBytes(StandardCharsets.ISO_8859_1), 0, bytes, moov, 4);
        var broken = Files.write(folder.resolve("broken.m4a"), bytes);

        assertThrows(IOException.class, () -> new WavConverter(folder).toWav(broken));
    }

    // JAAD fails to read the year box when the file also has iTunes tags.
    @Test
    @DisplayName("3GPPの録音年とiTunesのタグの両方を持つm4aを、録音年がないときと同じWAVに変換する")
    void converts_an_m4a_with_a_3gpp_recording_year_and_itunes_tags_to_the_same_wav_as_without_the_year()
        throws Exception {
        var folder = Files.createTempDirectory(
            Files.createDirectories(Path.of("target/wav-test")), "year"
        );
        var plain = Path.of("src/test/resources/id3/tagged.m4a");
        var withYear = Files.write(
            folder.resolve("year.m4a"), addRecordingYear(Files.readAllBytes(plain))
        );
        var converter = new WavConverter(folder);

        var wav = converter.toWav(withYear);

        assertEquals(-1, Files.mismatch(converter.toWav(plain), wav));
    }

    @Test
    @DisplayName("録音年を持つm4aを変換すると、専用フォルダにはWAVだけが残り、元のm4aは変わらない")
    void converting_an_m4a_with_a_recording_year_leaves_only_the_wav_and_keeps_the_source()
        throws Exception {
        var parent = Files.createTempDirectory(
            Files.createDirectories(Path.of("target/wav-test")), "year-copy"
        );
        var original = addRecordingYear(
            Files.readAllBytes(Path.of("src/test/resources/id3/tagged.m4a"))
        );
        var source = Files.write(parent.resolve("year.m4a"), original);
        var folder = parent.resolve("sss-music-player");

        var wav = new WavConverter(folder).toWav(source);

        assertArrayEquals(original, Files.readAllBytes(source));
        try (var left = Files.list(folder)) {
            assertEquals(List.of(wav), left.toList());
        }
    }

    @Test
    @DisplayName("一時WAVを、指定した専用フォルダに作る")
    void creates_the_temporary_wav_in_the_given_folder() throws Exception {
        var folder = Files.createTempDirectory(
            Files.createDirectories(Path.of("target/wav-test")), "folder"
        ).resolve("sss-music-player");

        var wav = new WavConverter(folder).toWav(Path.of("src/test/resources/id3/tagged.m4a"));

        assertEquals(folder, wav.getParent());
    }

    @Test
    @DisplayName("専用フォルダに残った一時WAVをすべて消す")
    void deletes_all_temporary_wavs_left_in_the_folder() throws Exception {
        var folder = Files.createTempDirectory(
            Files.createDirectories(Path.of("target/wav-test")), "leftovers"
        );
        Files.write(folder.resolve("1.wav"), new byte[16]);
        Files.write(folder.resolve("2.wav"), new byte[16]);

        new WavConverter(folder).deleteLeftovers();

        try (var left = Files.list(folder)) {
            assertEquals(List.of(), left.toList());
        }
    }

    @Test
    @DisplayName("専用フォルダがまだなければ、何もしない（初回の起動）")
    void does_nothing_when_the_folder_does_not_exist_yet() throws Exception {
        var folder = Files.createTempDirectory(
            Files.createDirectories(Path.of("target/wav-test")), "first"
        ).resolve("sss-music-player");

        assertDoesNotThrow(() -> new WavConverter(folder).deleteLeftovers());
    }

    // Another running copy of the app may be playing a WAV in the folder.
    @Test
    @EnabledOnOs(OS.WINDOWS)
    @DisplayName("開かれていて消せない一時WAVは残し、ほかの一時WAVを消す（アプリの同時起動）")
    void keeps_an_open_wav_and_deletes_the_others() throws Exception {
        var folder = Files.createTempDirectory(
            Files.createDirectories(Path.of("target/wav-test")), "open"
        );
        var open = Files.write(folder.resolve("1.wav"), new byte[16]);
        var closed = Files.write(folder.resolve("2.wav"), new byte[16]);

        // On Windows, a FileInputStream does not let others delete the file.
        try (var _ = new FileInputStream(open.toFile())) {
            new WavConverter(folder).deleteLeftovers();
        }

        assertAll(
            () -> assertTrue(Files.exists(open)),
            () -> assertFalse(Files.exists(closed))
        );
    }

    // Adds the 3GPP year box (yrrc) to the end of the user data box (udta) in
    // the movie box (moov). In tagged.m4a, moov is the last box and udta is the
    // last box in it, so the new box goes to the end of the file.
    private static byte[] addRecordingYear(byte[] m4a) {
        var text = new String(m4a, StandardCharsets.ISO_8859_1);
        var year = ByteBuffer.allocate(14).putInt(14)
            .put("yrrc".getBytes(StandardCharsets.ISO_8859_1)).putInt(0).putShort((short) 2015);
        var result = ByteBuffer.allocate(m4a.length + 14).put(m4a).put(year.array());
        for (var parent : List.of("moov", "udta")) {
            // The size of a box is the 4 bytes before its type.
            var size = text.indexOf(parent) - 4;
            result.putInt(size, result.getInt(size) + 14);
        }
        return result.array();
    }
}
