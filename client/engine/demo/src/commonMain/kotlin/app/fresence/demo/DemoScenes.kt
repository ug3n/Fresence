package app.fresence.demo

import app.fresence.model.AppModel
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.withFallback
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.place
import app.fresence.ui.onboarding.sample.ref
import app.fresence.ui.onboarding.sample.wire
import fresence.content.v1.Element
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneSizes
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.decodeBase64
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

// Copies of the "wire" of protocol/tests/cases/scene, pinned by DemoScenesTest.
internal const val GPU_CASE =
    "CAEVAACcQx0AAJBCIiptaXgocHJpbWFyeUNvbnRhaW5lcixlcnJvckNvbnRhaW5lciwwLjAwMCkq3QUKBGxhdmE6hgFtaXgobWl4KHByaW1hcnlD" +
        "b250YWluZXIsYXBhcnQocHJpbWFyeSxwcmltYXJ5Q29udGFpbmVyLDAuMjgpLDAuMzQwKSxtaXgoZXJyb3JDb250YWluZXIsYXBhcnQoZXJyb3Is" +
        "ZXJyb3JDb250YWluZXIsMC4yOCksMC4zNDApLDAuMDAwKUJQbWl4KGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSxhcGFydChl" +
        "cnJvcixlcnJvckNvbnRhaW5lciwwLjI4KSwwLjAwMCmCAfgDChYSFAoIuXd4Q9w7gUMVexSMQR3sUTg/CiISIAoUDg+WQrl9EkKHloxBh5akQaIl" +
        "M0IVzcwkQR3sUTg/CgUNHVryQAoWEhQKCCaWSUMmllNDFYItq0EdVg6tPgoiEiAKFMMQmEJRJzdCSWX9QaWyCkJSWU9CFbdiSUEdVg6tPgoFDTtP" +
        "IUEKFhIUCgjLrYhDy62NQxWIRspBHWq8dD8KIhIgChR4EppCrYAxQhUC7EEKAQJChQBLQhWh+G1BHWq8dD8KBQ1ncUlBChYSFAoIqgVmQ6oFcEMV" +
        "RlOVQR2q8RI/CiISIAoUVjuXQqAxI0Io+79BKPvXQcr+P0IVQ60vQR2q8RI/CgUNvKIQQQoWEhQKCH2AM0N9gD1DFUxstEEdpptEPgoiEiAKFDsb" +
        "kkLxKwpCtfplQVr9ikFXvyxCFS1DVEEdpptEPgoFDW2CKEAKFhIUCggzM4RDMzOJQxVThdNBHSlcTz8KIhIgChQAAJBCBiA0QsMT9EHiCQZC8QRN" +
        "QhUX2XhBHSlcTz8KBQ0AAAAAChYSFAoIhetSQ4XrXEMVEJKeQR3RIts+CiISIAoUAACQQiqyJUIKrsdBCq7fQYLrQUIVuY06QR3RIts+CgUNAAAA" +
        "ABIFDQAAcEEaBQ3hen5CIgUNZmbmPyoFDc3MjD8yBQ0AAJBAKnIKBWxhYmVsEgUNAACAQRoFDQAAgEE6M21peChvblByaW1hcnlDb250YWluZXIs" +
        "b25FcnJvckNvbnRhaW5lciwwLjAwMClAMC43OJIBJQoDR1BVEgRib2R5GgUNAABQQSIFDQAAHEMqBXN0YXJ0MgN0b3AqbQoFdmFsdWUSBQ0AAIBB" +
        "GgUNZmYIQjoubWl4KG9uUHJpbWFyeUNvbnRhaW5lcixvbkVycm9yQ29udGFpbmVyLDAuMDAwKZIBJQoDMzQlEgRoZXJvGgUNAAAIQiIFDQAAHEMq" +
        "BXN0YXJ0MgN0b3AqXwoEbm90ZRIFDbVfuEIaBQ2amWdCOjNtaXgob25QcmltYXJ5Q29udGFpbmVyLG9uRXJyb3JDb250YWluZXIsMC4wMDApQDAu" +
        "NziSARMKBDQ4wrASBGJvZHkaBQ0AAFBB"

internal const val COMMITS_CASE =
    "CAEVAACcQx0AABhDIhdzdXJmYWNlQ29udGFpbmVySGlnaGVzdCpACgV2YWx1ZRIFDQAAgEEaBQ0AABhCOglvblN1cmZhY2WSAR0KAjIzEgRoZXJv" +
        "GgUNAACIQiIFDQAAzEIyA3RvcCpRCgVsYWJlbBIFDQAAiEEaBQ0AAOBCOg5vblN1cmZhY2VAMC43OJIBKQoT0LTQvdGPINC/0L7QtNGA0Y/QtBIE" +
        "Ym9keRoFDQAAUEEiBQ0AANBCKkMKBGRheTASBQ23bQxDGgUNmpm5QSoFDQAAAAA6Dm9uU3VyZmFjZUAwLjIyahYKBmNpcmNsZRIFDRpnwkAaBQ0a" +
        "Z8JAKkMKBGRheTESBQ0lSSVDGgUNmpm5QSoFDQAAAAA6Dm9uU3VyZmFjZUAwLjIyahYKBmNpcmNsZRIFDRpnwkAaBQ0aZ8JAKnsKBGRheTISBQ2S" +
        "JD5DGgUNmpm5QSoFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwwLjUyMClq" +
        "HAoMbG9iZXM6NDowLjE4EgUNFHd/QRoFDRR3f0EqewoEZGF5MxIFDQAAV0MaBQ2amblBKgUNAAAAADpAbWl4KHByaW1hcnlDb250YWluZXIsYXBh" +
        "cnQocHJpbWFyeSxwcmltYXJ5Q29udGFpbmVyLDAuMjgpLDAuODgwKWocCgxsb2Jlczo3OjAuMTgSBQ2bP6NBGgUNmz+jQSp7CgRkYXk0EgUNbttv" +
        "QxoFDZqZuUEqBQ0AAAAAOkBtaXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlDb250YWluZXIsMC4yOCksMC42NDApahwK" +
        "DGxvYmVzOjU6MC4xOBIFDTqSi0EaBQ06kotBKnsKBGRheTUSBQ1uW4RDGgUNmpm5QSoFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0" +
        "KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwwLjQwMClqHAoMbG9iZXM6MzowLjE4EgUNs8lnQRoFDbPJZ0EqQwoEZGF5NhIFDSXJkEMa" +
        "BQ2amblBKgUNAAAAADoOb25TdXJmYWNlQDAuMjJqFgoGY2lyY2xlEgUNGmfCQBoFDRpnwkAqewoEZGF5NxIFDbdtDEMaBQ1mZkZCKgUNAAAAADpA" +
        "bWl4KHByaW1hcnlDb250YWluZXIsYXBhcnQocHJpbWFyeSxwcmltYXJ5Q29udGFpbmVyLDAuMjgpLDAuNjQwKWocCgxsb2Jlczo1OjAuMTgSBQ06" +
        "kotBGgUNOpKLQSp7CgRkYXk4EgUNJUklQxoFDWZmRkIqBQ0AAAAAOkBtaXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlD" +
        "b250YWluZXIsMC4yOCksMS4wMDApahwKDGxvYmVzOjg6MC4xOBIFDUsWr0EaBQ1LFq9BKnsKBGRheTkSBQ2SJD5DGgUNZmZGQioFDQAAAAA6QG1p" +
        "eChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwwLjUyMClqHAoMbG9iZXM6NDowLjE4EgUNFHd/" +
        "QRoFDRR3f0EqfAoFZGF5MTASBQ0AAFdDGgUNZmZGQioFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNv" +
        "bnRhaW5lciwwLjI4KSwwLjc2MClqHAoMbG9iZXM6NjowLjE4EgUN62iXQRoFDetol0EqfAoFZGF5MTESBQ1u229DGgUNZmZGQioFDQAAAAA6QG1p" +
        "eChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwwLjY0MClqHAoMbG9iZXM6NTowLjE4EgUNOpKL" +
        "QRoFDTqSi0EqfAoFZGF5MTISBQ1uW4RDGgUNZmZGQioFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNv" +
        "bnRhaW5lciwwLjI4KSwwLjQwMClqHAoMbG9iZXM6MzowLjE4EgUNs8lnQRoFDbPJZ0EqfAoFZGF5MTMSBQ0lyZBDGgUNZmZGQioFDQAAAAA6QG1p" +
        "eChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwwLjQwMClqHAoMbG9iZXM6MzowLjE4EgUNs8ln" +
        "QRoFDbPJZ0EqfAoFZGF5MTQSBQ23bQxDGgUNAACYQioFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNv" +
        "bnRhaW5lciwwLjI4KSwwLjg4MClqHAoMbG9iZXM6NzowLjE4EgUNmz+jQRoFDZs/o0EqfAoFZGF5MTUSBQ0lSSVDGgUNAACYQioFDQAAAAA6QG1p" +
        "eChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwxLjAwMClqHAoMbG9iZXM6OTowLjE4EgUN/Oy6" +
        "QRoFDfzsukEqfAoFZGF5MTYSBQ2SJD5DGgUNAACYQioFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNv" +
        "bnRhaW5lciwwLjI4KSwwLjY0MClqHAoMbG9iZXM6NTowLjE4EgUNOpKLQRoFDTqSi0EqfAoFZGF5MTcSBQ0AAFdDGgUNAACYQioFDQAAAAA6QG1p" +
        "eChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwwLjUyMClqHAoMbG9iZXM6NDowLjE4EgUNFHd/" +
        "QRoFDRR3f0EqfAoFZGF5MTgSBQ1u229DGgUNAACYQioFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNv" +
        "bnRhaW5lciwwLjI4KSwwLjc2MClqHAoMbG9iZXM6NjowLjE4EgUN62iXQRoFDetol0EqfAoFZGF5MTkSBQ1uW4RDGgUNAACYQioFDQAAAAA6QG1p" +
        "eChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwwLjQwMClqHAoMbG9iZXM6MzowLjE4EgUNs8ln" +
        "QRoFDbPJZ0EqfAoFZGF5MjASBQ0lyZBDGgUNAACYQioFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNv" +
        "bnRhaW5lciwwLjI4KSwwLjUyMClqHAoMbG9iZXM6NDowLjE4EgUNFHd/QRoFDRR3f0EqfAoFZGF5MjESBQ23bQxDGgUNzczMQioFDQAAAAA6QG1p" +
        "eChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwxLjAwMClqHAoMbG9iZXM6ODowLjE4EgUNSxav" +
        "QRoFDUsWr0EqfAoFZGF5MjISBQ0lSSVDGgUNzczMQioFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNv" +
        "bnRhaW5lciwwLjI4KSwwLjY0MClqHAoMbG9iZXM6NTowLjE4EgUNOpKLQRoFDTqSi0EqfAoFZGF5MjMSBQ2SJD5DGgUNzczMQioFDQAAAAA6QG1p" +
        "eChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNvbnRhaW5lciwwLjI4KSwwLjUyMClqHAoMbG9iZXM6NDowLjE4EgUNFHd/" +
        "QRoFDRR3f0EqfQoFZGF5MjQSBQ0AAFdDGgUNzczMQioFDQAAAAA6QG1peChwcmltYXJ5Q29udGFpbmVyLGFwYXJ0KHByaW1hcnkscHJpbWFyeUNv" +
        "bnRhaW5lciwwLjI4KSwxLjAwMClqHQoNbG9iZXM6MTE6MC4xOBIFDfzsukEaBQ387LpBKnwKBWRheTI1EgUNbttvQxoFDc3MzEIqBQ0AAAAAOkBt" +
        "aXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlDb250YWluZXIsMC4yOCksMC40MDApahwKDGxvYmVzOjM6MC4xOBIFDbPJ" +
        "Z0EaBQ2zyWdBKnwKBWRheTI2EgUNbluEQxoFDc3MzEIqBQ0AAAAAOkBtaXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlD" +
        "b250YWluZXIsMC4yOCksMC42NDApahwKDGxvYmVzOjU6MC4xOBIFDTqSi0EaBQ06kotBKnwKBWRheTI3EgUNJcmQQxoFDc3MzEIqBQ0AAAAAOkBt" +
        "aXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlDb250YWluZXIsMC4yOCksMC43NjApahwKDGxvYmVzOjY6MC4xOBIFDeto" +
        "l0EaBQ3raJdBKnwKBWRheTI4EgUNt20MQxoFDc3MAEMqBQ0AAAAAOkBtaXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlD" +
        "b250YWluZXIsMC4yOCksMC41MjApahwKDGxvYmVzOjQ6MC4xOBIFDRR3f0EaBQ0Ud39BKnwKBWRheTI5EgUNJUklQxoFDc3MAEMqBQ0AAAAAOkBt" +
        "aXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlDb250YWluZXIsMC4yOCksMC40MDApahwKDGxvYmVzOjM6MC4xOBIFDbPJ" +
        "Z0EaBQ2zyWdBKnwKBWRheTMwEgUNkiQ+QxoFDc3MAEMqBQ0AAAAAOkBtaXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlD" +
        "b250YWluZXIsMC4yOCksMC42NDApahwKDGxvYmVzOjU6MC4xOBIFDTqSi0EaBQ06kotBKnwKBWRheTMxEgUNAABXQxoFDc3MAEMqBQ0AAAAAOkBt" +
        "aXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlDb250YWluZXIsMC4yOCksMC41MjApahwKDGxvYmVzOjQ6MC4xOBIFDRR3" +
        "f0EaBQ0Ud39BKnwKBWRheTMyEgUNbttvQxoFDc3MAEMqBQ0AAAAAOkBtaXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlD" +
        "b250YWluZXIsMC4yOCksMC44ODApahwKDGxvYmVzOjc6MC4xOBIFDZs/o0EaBQ2bP6NBKnwKBWRheTMzEgUNbluEQxoFDc3MAEMqBQ0AAAAAOkBt" +
        "aXgocHJpbWFyeUNvbnRhaW5lcixhcGFydChwcmltYXJ5LHByaW1hcnlDb250YWluZXIsMC4yOCksMC42NDApahwKDGxvYmVzOjU6MC4xOBIFDTqS" +
        "i0EaBQ06kotBKlMKBWRheTM0EgUNJcmQQxoFDc3MAEMqExIRCggAAAAAAAC0QxUAAMBBIAE6CHRlcnRpYXJ5ah0KDWxvYmVzOjEwOjAuMTgSBQ38" +
        "7LpBGgUN/Oy6QQ=="

internal fun gpuScene(): Scene = decoded(GPU_CASE)

internal fun commitsScene(): Scene = decoded(COMMITS_CASE).let { scene -> scene.copy(nodes = scene.nodes.map { it.calm() }) }

fun AppModel.withSceneTiles(now: Instant): AppModel {
    val office = cards[Sample.office] ?: return this
    val anton = office[Sample.anton] ?: return this
    return copy(cards = cards + (Sample.office to office + (Sample.anton to anton.withSceneTiles(now))))
}

private fun MemberCard.withSceneTiles(now: Instant): MemberCard {
    val tiles = listOf(
        DemoTile("tile_commits", "Commits", place(0, 0, 4, 2), commitsScene()),
        DemoTile("tile_gpu", "GPU", place(0, 2, 4, 1), gpuScene()),
    )
    val observed = tiles.associate {
        ElementId(it.id) to
            Element(id = it.id, scene = SceneSizes(listOf(it.drawing())), observed_at = wire(now), valid_for = wire(1.days))
    }
    val layout = card.layout ?: Layout()
    return copy(
        card = card.copy(layout = layout.copy(detail = tiles.map { it.widget() })).withFallback(),
        elements = elements + (Sample.antonPc to elements[Sample.antonPc].orEmpty() + observed),
    )
}

private class DemoTile(val id: String, val label: String, val at: Place, val scene: Scene) {
    fun widget() = Widget(scene = SceneTile(ref = ref(id)), place = at, label = label)

    fun drawing() = SceneDrawing(cols = at.cols, rows = at.rows, scene = scene)
}

private fun decoded(wire: String): Scene = Scene.ADAPTER.decode(checkNotNull(wire.decodeBase64()))

private fun SceneNode.calm(): SceneNode = copy(
    rotate = null,
    text = text?.let { if (it.text.all { char -> char.code < 128 }) it else it.copy(text = "day streak") },
)
