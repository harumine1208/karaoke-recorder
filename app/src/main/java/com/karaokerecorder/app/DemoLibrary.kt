package com.karaokerecorder.app

import java.time.OffsetDateTime

internal object DemoLibrary {
    val store = Store("store-1", "カラオケ店A")
    val machine = Machine("machine-1", "LIVE DAM Ai")
    val mic = Mic("mic-1", "店のマイク")
    private val bestAt = OffsetDateTime.now().minusHours(2)

    val sessions = listOf(
        Session(
            "visit-1", bestAt.minusMinutes(75),
            store.id, machine.id, mic.id, "203", Rating.FOUR,
        ),
        Session(
            "visit-2", bestAt.minusDays(25),
            store.id, machine.id, mic.id, "105", Rating.THREE,
        ),
        Session("visit-3", bestAt.minusDays(50)),
    )

    val songs = listOf(
        Song(
            id = "sunny", title = "ただ君に晴れ", artist = "ヨルシカ",
            difficulty = Difficulty(Rating.FOUR, Rating.TWO, Rating.FIVE, Rating.THREE, Rating.THREE, Rating.FOUR, Rating.FOUR),
            completeness = Rating.THREE, generalAppeal = Rating.FOUR,
            originalRange = VocalRange(highest = 69, lowest = 48, sourceNote = "表示確認用"),
            usualKeyShift = -2, bestRecordingId = "sunny-best",
            bestTakeHistory = listOf(BestTakeChange(bestAt, null, "sunny-best")),
            spotify = spotify("3wJHCry960drNlAUGrJLmz"),
            artworkFile = "sunny.webp",
        ),
        Song(
            id = "thought", title = "思想犯", artist = "ヨルシカ",
            difficulty = Difficulty(Rating.FIVE, Rating.THREE, Rating.FOUR, Rating.FOUR, Rating.FOUR, Rating.FIVE, Rating.FOUR),
            completeness = Rating.TWO, generalAppeal = Rating.THREE,
            originalRange = VocalRange(highest = 71, lowest = 52),
            usualKeyShift = -1, spotify = spotify("5o3LSzu8xCMDpbAwm4dZ46"),
            artworkFile = "thought.webp",
        ),
        Song(
            id = "blue", title = "青のすみか", artist = "キタニタツヤ",
            difficulty = Difficulty(Rating.FOUR, Rating.THREE, Rating.FOUR, Rating.THREE, Rating.FIVE, Rating.FOUR, Rating.FOUR),
            completeness = Rating.FOUR, generalAppeal = Rating.FIVE,
            originalRange = VocalRange(highest = 68, lowest = 47),
            artworkFile = "blue.webp",
        ),
        Song(
            id = "bloom", title = "春泥棒", artist = "ヨルシカ",
            difficulty = Difficulty(Rating.THREE, Rating.TWO, Rating.FOUR, Rating.THREE, Rating.THREE, Rating.THREE, Rating.FOUR),
            completeness = Rating.FIVE, generalAppeal = Rating.FOUR,
            originalRange = VocalRange(highest = 70, lowest = 49),
            usualKeyShift = -3, artworkFile = "bloom.webp",
        ),
    )

    val recordings = listOf(
        recording("sunny-best", "sunny", sessions[0], RecordingType.REC, bestAt, 204_000, 2, -2).copy(
            isBest = true, skillRating = Rating.FOUR, pitchRating = Rating.THREE,
            markers = listOf(Marker(83_000, "サビ")),
        ),
        recording("sunny-practice", "sunny", sessions[0], RecordingType.PRACTICE, bestAt.minusMinutes(24), 87_000, 1, -1).copy(
            purposeTags = setOf(PracticePurpose.CHORUS, PracticePurpose.KEY_TEST),
        ),
        recording("sunny-1", "sunny", sessions[1], RecordingType.REC, sessions[1].startedAt.plusMinutes(32), 198_000, 1, 0).copy(
            skillRating = Rating.THREE,
        ),
        recording("thought-1", "thought", sessions[0], RecordingType.PRACTICE, bestAt.minusMinutes(12), 102_000, 1, -1),
        recording("blue-1", "blue", sessions[1], RecordingType.REC, sessions[1].startedAt.plusMinutes(14), 196_000, 1, 0),
        recording("bloom-1", "bloom", sessions[2], RecordingType.REC, sessions[2].startedAt.plusMinutes(35), 286_000, 1, -3),
    )

    private fun spotify(trackId: String) = SpotifyTrack(trackId, "https://open.spotify.com/track/$trackId")

    private fun recording(
        id: String,
        songId: String,
        session: Session,
        type: RecordingType,
        time: OffsetDateTime,
        durationMs: Long,
        number: Int,
        shift: Int,
    ) = Recording(
        id = id,
        songId = songId,
        sessionId = session.id,
        type = type,
        recordedAt = time,
        durationMs = durationMs,
        takeNumber = number,
        keyShift = shift,
    )
}
