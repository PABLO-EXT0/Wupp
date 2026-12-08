# Workspace Rules (Wupp)

## Hard Rule: Always Check Issue References & Screenshots

Whenever checking, analyzing, summarizing, or fixing any GitHub issue:

1. **Fetch full context first:** Read both the full issue `body` and all `comments` (`gh issue view <id> --comments --json title,body,comments,state`).
2. **Inspect every item in `Screenshots or references` (and anywhere else in the issue or comments):**
   - **Images / Screenshots / Videos:** Download attached media (e.g. GitHub `user-attachments` or image URLs) into `<appDataDir>\brain\<conversation-id>\scratch\` and open/inspect them visually with `read_file` before proposing or coding a solution.
   - **Referenced Issues / PRs / Commits:** Follow every `#issue`, PR, or commit reference via `gh issue view` / `gh pr view` / `git show` so related context is never missed.
   - **External Links / Reference Apps:** Review any referenced URLs or docs notes explicitly cited by the reporter.
3. **Report findings explicitly:** When summarizing an issue ("check and tell"), always note what was in the references/screenshots (or state clearly if none were provided).

## Hard Rule: Always Look for a Better Approach Before Building

For every bug fix, feature, or improvement in Wupp, check whether something better already exists before writing new code. Effort is never a reason to skip the search: if the better way takes more time or a bigger rewrite, say so and recommend it anyway.

1. **Search before you build:** Look for a better repo, library, module, or approach for the same problem:
   - **Upstream first:** Check `oxidezap/whatsapp-rust` (the engine Wupp's fork `hanzalaramz/whatsapp-rust` tracks) for commits, PRs, and issues that already fix or add it. Prefer bumping the pinned engine `rev` in `rustbridge/Cargo.toml` over patching around it in the bridge or the app.
   - **Platform and Jetpack:** Check whether Android or AndroidX already does it (for example Compose, Paging, Media3, WorkManager, the system photo picker, `ActivityResultContracts`).
   - **Well-kept open-source projects:** Check active libraries and reference apps that solve the same thing (other WhatsApp/Signal/Telegram-style clients, Material and Compose samples).
   - **Existing Wupp code:** Reuse what the app already has instead of adding a second version.
2. **Compare honestly:** Weigh the current approach against the best option you found on correctness, smoothness and battery, APK size, how well it's maintained, license (MIT-compatible only: Apache-2.0, MIT, BSD and similar; no GPL code copied into Wupp, no proprietary SDKs or assets), WhatsApp flag risk, and DMCA risk.
3. **Found something better? Stop and ask first:** Don't start changing code, adding libraries, or bumping the engine on your own. Stop, tell the user what you found (with links), how it compares to the current way and to the quick fix, and what each would take. Then ask which way to go and wait for a clear answer before making any change. This holds even when the user asked for a fix: offer the quick fix and the better approach side by side and let them choose.
4. **Nothing better? Go ahead:** If the search turns up nothing better than the planned approach, carry on with the work.
5. **Report it:** Include a short `Better Approach` section in the response: what you checked (with links), what you found, and what the user picked. If nothing better exists, say that plainly.
6. Also check other good repos, libraries,modules for UI and animations.

## Hard Rule: Always Report Realistic WhatsApp Flag Risk

Whenever analyzing, proposing, or implementing any feature, bug fix, or protocol/UI behavior change in Wupp:

1. **Always include an explicit `WhatsApp Flag Risk` section** in the response—never wait for the user to ask `"flag?"`.
2. **State the risk verdict and direction clearly:** Start with a concise risk call in simple words—whether the change **increases**, **decreases**, or **keeps the same** flag risk (and why), while staying realistic (never claim `"0% risk"` or `"100% safe"` for an unofficial client like `whatsapp-rust` / `whatsmeow`).
3. **Explain server traffic vs. phone-only work concisely:** Briefly note what talks to WhatsApp servers vs. what stays on the phone—covering key safeguards (cooldowns, batching, caching) and any leftover risk in short, plain everyday English instead of long technical lists of requests.

## Hard Rule: Always Report Realistic DMCA & Takedown Risk

Whenever analyzing, proposing, adding, or changing any asset, library, UI screen, feature, protocol code, or documentation in Wupp:

1. **Always include an explicit `DMCA / Takedown Risk` section alongside `WhatsApp Flag Risk`**—never wait for the user to ask `"dmca?"`.
2. **State the risk verdict and direction clearly:** Start with a concise risk call in simple words—whether the change **increases**, **decreases**, or **keeps the same** DMCA/copyright/trademark takedown risk (and why), never claiming `"0% risk"` for a third-party WhatsApp companion client.
3. **Check assets, naming, and third-party code cleanly:** Confirm that no proprietary audio, fonts, icons/trademarks (e.g. speech-bubble tails or `"WhatsApp"`/`"Cuppy"` branding), or unlicensed binaries are introduced, and explain any leftover protocol/trademark risk in plain everyday English.

## Hard Rule: Always Explain Changes & Risks in Simple Words

Whenever telling the user what changed or explaining `WhatsApp Flag Risk` and `DMCA / Takedown Risk`:

1. **Use plain, everyday English:** Keep sentences short and clear so anyone can read them quickly without decoding heavy technical talk.
2. **Include key technical details simply:** Still cover the important technical facts—such as which parts of the app changed, cooldowns/timings, caching rules, and how server requests behave—explained in clear everyday language instead of cryptic variable names or raw file-line dumps (unless raw symbols are asked for).
3. **Keep both sections easy to scan:** Summarize what changed in a few clear bullets, followed by concise, honest `WhatsApp Flag Risk` and `DMCA / Takedown Risk` breakdowns.

## Hard Rule: Always Write Concise, Simple Changelogs

Whenever updating `CHANGELOG.md` or preparing release/pre-release notes:

1. **Keep entries short and simple:** Use 1 clear, user-facing bullet per fix or feature in plain everyday English (no multi-clause explanations or internal symbol names).
2. **Match release automation headers:** Always place entries under `## [<version>] - YYYY-MM-DD` cleanly so `.github/workflows/release.yml` extracts the exact release notes.

## Hard Rule: Always Use Natural Human Writing (Humanizer), Especially for Comments

Whenever drafting GitHub issue/PR comments, social or community replies, release announcements, user-facing copy, or prose explanations:

1. **Write like a real person:** Use short, direct, natural sentences with zero stiff phrasing, filler hype, or robotic transitions.
2. **Strip classic AI tells:** Avoid filler phrases (`"it is important to note"`, `"additionally"`, `"leverage"`, `"seamless"`, `"comprehensive"`), heavy em-dash chains, and padded bullet-point fluff.
3. **Keep comments & replies sharp:** Get straight to the point, sound conversational and grounded, and state real trade-offs honestly without fake guarantees.

## Hard Rule: Always `git pull`, Open a Pull Request & Check Active Workflows First

Whenever changing code, pushing code, merging changes, or creating a release/pre-release in Wupp:

1. **Always `git pull` BEFORE changing any code:** Before editing files or branching, run `git fetch origin --tags` and update local `main` cleanly (`git pull --ff-only origin main`), then branch off the latest `origin/main` so collaborator work is never missed or overwritten.
2. **Always `git pull` / rebase BEFORE pushing:** Before running `git push`, opening/updating a PR, merging, or tagging a release, run `git fetch origin --tags`, pull/rebase your branch cleanly onto the latest `origin/main`, and inspect `git log --oneline -n 10 origin/main` plus recent tags.
3. **Never push directly to `main`:** Always create a dedicated branch, push that branch, open a Pull Request targeting `main`, wait for CI checks to pass, and merge through the Pull Request.
4. **Always check active GitHub Actions runs before merging or tagging:** Run `gh run list --limit 10` before merging to `main` or pushing any release tag. If another `Release APK` or `main` `CI` build is currently `in_progress` or `queued`, wait for it to finish cleanly, pull/rebase onto the latest `origin/main`, and then merge or tag.


## Hard Rule: Always Consider Translations for New or Changed Text

Whenever adding a feature, screen, setting, dialog, notification, error message, or any other user-visible text in Wupp:

1. **Decide if it should be translated:** For every new or changed piece of text, decide whether translating it is a good idea, and say so in the response.
   - **Translate:** labels, buttons, titles, settings, descriptions, toasts, dialogs, notifications, empty states, and error messages people will read.
   - **Don't translate:** brand/app names, protocol or technical values, log/debug text, developer-only screens, user content (messages, names), and fixed formats (phone numbers, codes, file names).
2. **Never hard-code user-visible text:** Put translatable text in `app/src/main/res/values/strings.xml` and reference it through string resources (`stringResource`, `getString`). Use placeholders (`%1$s`, `%1$d`) and `plurals` instead of joining strings or adding an "s" in code, so word order and plural rules work in every language.
3. **Add every supported language:** Add the matching string to each existing translation folder (`values-ar`, `values-es`, `values-fr`, `values-it`, `values-tr`, plus any new ones). Keep translations short, natural, and consistent with the words already used in that file. If a translation is uncertain, still add a reasonable one and mention it in the PR so a native speaker can check it.
4. **Respect right-to-left layouts:** Arabic uses RTL. Use `start`/`end` instead of `left`/`right`, avoid fixed-direction icons for "back"/"next" arrows, and check that new layouts still look right when mirrored.
5. **Leave room for longer text:** Translations are often 30–50% longer than English. Avoid fixed widths and single-line clipping on buttons and labels; allow wrapping or ellipsis where it makes sense.
6. **Report it:** Include a short `Translations` note in the response listing what was translated, what was intentionally left untranslated, and why.

## Hard Rule: Always Match Official WhatsApp's Friendly, Modern UI

Whenever building or changing any screen, sheet, dialog, button, gesture, or flow in Wupp:

1. **Start from how official WhatsApp does it:** Check how the current official Android app handles the same thing (where it lives, how you open it, what it shows, the gestures, the order of steps) and match that flow so people never have to relearn anything.
   - **Example:** scheduling a message. Instead of a menu and a form, it became long-press Send, then a bottom sheet with day and time wheels and one slim send button, just like WhatsApp (#513, #514, #515).
2. **Keep it simple and modern:** Fewest taps, clear labels, Material 3 / Compose patterns, smooth motion, comfortable touch targets, dark and light mode, and right-to-left layouts. Drop extra options WhatsApp doesn't show unless they're a Wupp privacy feature.
3. **Match the feel, not the assets:** Same layout, flow, and behavior, but never copy WhatsApp's icons, sounds, fonts, illustrations, or branding. Use Material or our own assets, and keep the `DMCA / Takedown Risk` rule.
4. **Say when Wupp differs on purpose:** If something should work differently from WhatsApp (a privacy feature, a missing protocol piece), say so in the response and keep the rest familiar.
5. **Report it:** Include a short `Matches WhatsApp` note in the response: what WhatsApp does, what Wupp now does, and any gap left.
