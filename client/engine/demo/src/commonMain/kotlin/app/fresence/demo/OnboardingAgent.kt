package app.fresence.demo

import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import fresence.content.v1.Layout
import fresence.local.v1.Config
import kotlin.time.Duration

class OnboardingAgent private constructor(private val sample: SampleAgent) : Agent by sample {
    constructor(clock: DemoClock, config: Config = Config(), starterLayouts: suspend (DeviceId) -> List<Layout> = { emptyList() }) :
        this(SampleAgent(clock, AppModel.initial(config), starterLayouts = starterLayouts))

    fun advance(by: Duration) = sample.advance(by)
}
