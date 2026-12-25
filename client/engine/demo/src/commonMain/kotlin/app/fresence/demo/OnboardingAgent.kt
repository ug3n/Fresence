package app.fresence.demo

import app.fresence.model.Agent
import app.fresence.model.AppModel
import fresence.local.v1.Config
import kotlin.time.Duration

class OnboardingAgent private constructor(private val sample: SampleAgent) : Agent by sample {
    constructor(clock: DemoClock, config: Config = Config()) : this(SampleAgent(clock, AppModel.initial(config)))

    fun advance(by: Duration) = sample.advance(by)
}
