package app.fresence.desktop.snapshot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.withAvatar
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorState
import app.fresence.ui.model.Presence
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleAvatar
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.settings.ProfilePage
import app.fresence.ui.settings.SettingsState
import okio.ByteString
import org.junit.Rule
import kotlin.test.Test

private const val LARGE_FONT = 1.3f

@OptIn(ExperimentalTestApi::class)
class AvatarSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()
    private val platform = object : app.fresence.ui.platform.Platform by SnapshotPlatform() {
        override val photoSources = object : PhotoSources {
            override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)
            override suspend fun pick(source: PhotoSource) = "portrait.jpg"
        }
    }
    private val desktopPlatform = object : app.fresence.ui.platform.Platform by SnapshotPlatform() {
        override val photoSources = object : PhotoSources {
            override val sources = listOf(PhotoSource.FILE)
            override suspend fun pick(source: PhotoSource) = "portrait.jpg"
        }
    }

    @Test
    @Snapshot("member-avatar#viewers-draw-the-avatar")
    fun presenceOnPictures() = rule.screen(360, 400, dark = true, make = { sampleModel(DemoClock().now()) }, check = TextsLaidOut) { model ->
        val bytes = SampleAvatar.toByteArray()
        val image = rememberAvatarImage(SampleAvatar)
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            for ((label, presence, dnd) in listOf(
                Triple("Online", Presence.Online, false),
                Triple("Offline", Presence.Offline(null), false),
                Triple("Do not disturb", Presence.Online, true),
                Triple("Incognito", Presence.Incognito(null, null), false),
            )) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar("Theo", presence, 56.dp, dnd = dnd, image = image)
                    Text(label)
                }
            }
        }
    }

    @Test
    @Snapshot("member-avatar#setting-the-main-avatar")
    fun accountPhotoChoices() = rule.screen(360, 760, dark = true, make = { scope ->
        val clock = DemoClock()
        SettingsState(SampleAgent(clock, withOwnAvatar(sampleModel(clock.now()))), "0.9.0").also { it.editAvatar() }
    }, check = TextsLaidOut) { state ->
        ProfilePage(state, platform, onBack = {})
    }

    @Test
    @Snapshot("member-avatar#photo-page")
    fun removedPhotoOffersUndo() = rule.screen(360, 760, dark = true, make = { scope ->
        val clock = DemoClock()
        SettingsState(SampleAgent(clock, withOwnAvatar(sampleModel(clock.now()))), "0.9.0").also {
            it.editAvatar()
            it.avatar.remove()
        }
    }, check = TextsLaidOut) { state ->
        ProfilePage(state, platform, onBack = {})
    }

    @Test
    @Snapshot("member-avatar#photo-page/no-photo-yet")
    fun photoPageWithoutAPhoto() = rule.screen(360, 760, dark = true, make = { scope ->
        SettingsState(SampleAgent(DemoClock()), "0.9.0").also { it.editAvatar() }
    }, check = TextsLaidOut) { state ->
        ProfilePage(state, platform, onBack = {})
    }

    @Test
    @Snapshot("member-avatar#photo-page")
    fun photoPageOnDesktop() = rule.screen(1920, 1080, dark = true, make = { scope ->
        val clock = DemoClock()
        SettingsState(SampleAgent(clock, withOwnAvatar(sampleModel(clock.now()))), "0.9.0").also { it.editAvatar() }
    }, check = TextsLaidOut) { state ->
        ProfilePage(state, desktopPlatform, onBack = {})
    }

    @Test
    @Snapshot("member-avatar#setting-a-room-avatar")
    fun roomPhotoPage() = rule.screen(360, 760, dark = true, make = { scope ->
        val clock = DemoClock()
        EditorState(SampleAgent(clock, withOwnAvatar(sampleModel(clock.now()))), platform.builtinSources, Sample.weekend).also { it.editAvatar() }
    }, check = TextsLaidOut) { state ->
        CardEditor(state, platform, onBack = {})
    }

    @Test
    @Snapshot("member-avatar#crop-before-saving")
    fun cropPickedPhoto() = rule.screen(360, 760, dark = true, make = { scope ->
        SettingsState(SampleAgent(DemoClock()), "0.9.0").also {
            it.editAvatar()
            it.avatar.pick(platform.photoSources, PhotoSource.GALLERY)
        }
    }, act = { state -> waitUntil(timeoutMillis = 5_000) { state.avatar.ui.preview != null } }, check = TextsLaidOut) { state ->
        ProfilePage(state, platform, onBack = {})
    }

    @Test
    @Snapshot("member-avatar#crop-before-saving")
    fun cropSaveFailed() = cropThatFailsToSave(fontScale = 1f)

    @Test
    @Snapshot("member-avatar#crop-before-saving")
    fun cropSaveFailedLargeFont() = cropThatFailsToSave(fontScale = LARGE_FONT)

    @Test
    @Snapshot("member-avatar#crop-before-saving")
    fun cropSaveTooLarge() = cropThatFailsToSave(fontScale = 1f, error = ClientError.Limit("avatar_too_large", null))

    @Test
    @Snapshot("member-avatar#crop-before-saving")
    fun cropSaveTooLargeLargeFont() = cropThatFailsToSave(fontScale = LARGE_FONT, error = ClientError.Limit("avatar_too_large", null))

    private fun cropThatFailsToSave(fontScale: Float, error: ClientError = ClientError.Offline) =
        rule.screen(360, 760, dark = true, fontScale = fontScale, make = { scope ->
            val sample = SampleAgent(DemoClock())
            val offline = object : Agent by sample {
                override suspend fun setAvatar(room: RoomId?, image: ByteString) = throw error
            }
            SettingsState(offline, "0.9.0").also {
                it.editAvatar()
                it.avatar.pick(platform.photoSources, PhotoSource.GALLERY)
            }
        }, act = { state ->
            waitUntil(timeoutMillis = 5_000) { state.avatar.ui.preview != null }
            onNodeWithText("Save").performClick()
            waitUntil(timeoutMillis = 5_000) { state.avatar.ui.saveFailure != null }
            waitForIdle()
        }, check = TextsLaidOut) { state ->
            ProfilePage(state, platform, onBack = {})
        }

    @Test
    @Snapshot("member-avatar#crop-before-saving/turned-photo")
    fun cropTurnedPhoto() = rule.screen(360, 760, dark = true, make = { scope ->
        SettingsState(SampleAgent(DemoClock()), "0.9.0").also {
            it.editAvatar()
            it.avatar.pick(platform.photoSources, PhotoSource.GALLERY)
        }
    }, act = { state ->
        waitUntil(timeoutMillis = 5_000) { state.avatar.ui.preview != null }
        onNodeWithContentDescription("Rotate").performTouchInput { click() }
        waitForIdle()
    }, check = TextsLaidOut) { state ->
        ProfilePage(state, platform, onBack = {})
    }

    @Test
    @Snapshot("member-avatar#crop-before-saving")
    fun cropOnDesktop() = rule.screen(1100, 700, dark = true, make = { scope ->
        SettingsState(SampleAgent(DemoClock()), "0.9.0").also {
            it.editAvatar()
            it.avatar.pick(desktopPlatform.photoSources, PhotoSource.FILE)
        }
    }, act = { state -> waitUntil(timeoutMillis = 5_000) { state.avatar.ui.preview != null } }, check = TextsLaidOut) { state ->
        ProfilePage(state, desktopPlatform, onBack = {})
    }

    @Test
    @Snapshot("member-avatar#setting-a-room-avatar")
    fun roomAvatarOverride() = rule.screen(360, 760, dark = true, make = { scope ->
        val clock = DemoClock()
        EditorState(SampleAgent(clock, withOwnAvatar(sampleModel(clock.now()))), platform.builtinSources, Sample.weekend)
    }, check = TextsLaidOut) { state ->
        CardEditor(state, platform, onBack = {})
    }

    private fun withOwnAvatar(model: AppModel): AppModel {
        val me = model.me!!
        val bytes = SampleAvatar
        val content = me.content.withAvatar(null, bytes).withAvatar(Sample.weekend, bytes)
        return model.copy(me = me.copy(content = content))
    }
}
