package app.fresence.ui.editor

import app.fresence.ui.platform.CommandShell
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.example_commits
import app.fresence.ui.resources.example_current_user
import app.fresence.ui.resources.example_day
import app.fresence.ui.resources.example_ping
import app.fresence.ui.resources.example_updates
import app.fresence.ui.resources.example_usd
import app.fresence.ui.resources.example_volume
import app.fresence.ui.resources.example_windows_open
import fresence.local.v1.Command
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ValueExample(val name: StringResource, val command: Command)

private const val POWERSHELL = "powershell -NoProfile -Command"

private fun command(name: StringResource, command: String, every: Duration) =
    ValueExample(name, Command(command = command, interval_s = every.inWholeSeconds.toInt()))

private fun powershell(name: StringResource, script: String, every: Duration) = command(name, "$POWERSHELL \"$script\"", every)

@Suppress("ktlint:standard:max-line-length")
fun CommandShell.examples(): List<ValueExample> = when (this) {
    CommandShell.SH -> listOf(
        command(Res.string.example_current_user, "whoami", 1.hours),
        command(Res.string.example_ping, """ping -c1 -W1 1.1.1.1 | sed -n 's/.*time=\([0-9.]*\).*/\1 ms/p'""", 30.seconds),
        command(
            Res.string.example_usd,
            """curl -s https://www.cbr-xml-daily.ru/daily_json.js | jq -r '.Valute.USD.Value * 100 | round / 100 | "\(.) ₽"'""",
            1.hours,
        ),
        command(
            Res.string.example_commits,
            """find ~ -maxdepth 3 -name .git -type d 2>/dev/null | xargs -I{} sh -c 'git -C {}/.. log --since=midnight --format=%ae 2>/dev/null | grep -xF "$(git -C {}/.. config user.email)"' | wc -l""",
            5.minutes,
        ),
        command(Res.string.example_updates, "checkupdates | wc -l", 1.hours),
        command(
            Res.string.example_volume,
            """wpctl get-volume @DEFAULT_AUDIO_SINK@ | awk '{v = $2 > 1 ? 1 : $2; printf "{\"text\": \"%d%%\", \"fill\": %.2f}", v * 100, v}'""",
            5.seconds,
        ),
        command(
            Res.string.example_day,
            """date +'%H %M %S' | awk '{s = $1 * 3600 + $2 * 60 + $3; printf "{\"text\": \"%d%%\", \"fill\": %.3f}", s / 864, s / 86400}'""",
            1.minutes,
        ),
    )
    CommandShell.CMD -> listOf(
        command(Res.string.example_current_user, "whoami", 1.hours),
        powershell(Res.string.example_ping, "'{0} ms' -f (Test-Connection 1.1.1.1 -Count 1).ResponseTime", 30.seconds),
        powershell(Res.string.example_usd, "'{0:N2} RUB' -f (Invoke-RestMethod https://www.cbr-xml-daily.ru/daily_json.js).Valute.USD.Value", 1.hours),
        powershell(Res.string.example_windows_open, "(Get-Process | ? MainWindowTitle).Count", 1.minutes),
        powershell(
            Res.string.example_day,
            "@{text = '{0:P0}' -f ((Get-Date).TimeOfDay.TotalDays); fill = [math]::Round((Get-Date).TimeOfDay.TotalDays, 3)} | ConvertTo-Json -Compress",
            1.minutes,
        ),
    )
}
