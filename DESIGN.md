# SOSwitch Design Rules

**Read this before designing or coding any screen.** If a request conflicts with these rules, stop and ask. Don't improvise a style.

## 1. What SOSwitch should feel like

SOSwitch is a safety tool for older adults and their families. It should feel like something **a careful person made by hand for their grandmother**: plain, sturdy, warm and obvious. Think of a good kettle, a light switch or a bus-stop sign, not a tech startup.

Every screen answers one question first: **"Am I protected, and who will come if I need help?"**

Our references are simple utility apps with **one big obvious action, flat solid colour, large bold labels and real content**. Examples include emergency apps built around a single huge Help or SOS button, Google's Clock and Phone apps, and Apple's Emergency SOS screen. We borrow their clarity, not their decoration.

## 2. The ban list (instant "AI look")

If any of these appear on a user screen, the screen is wrong.

**Type and text**
- Inter, Space Grotesk, Geist or Instrument Serif, or a serif italic "accent word" in a sans headline.
- Italics for emphasis. Use weight or size instead, or nothing.
- Tight or negative letter-spacing on headlines. Keep the font's default spacing.
- ALL CAPS subtitles, letter-spaced labels, or "eyebrow" text above a heading.
- Monospace fonts anywhere outside the developer screen.
- Section numbers like "01 / 02 / 03" and numbered step badges.
- Full stops at the end of titles or button labels.
- Code-style breadcrumbs or build tags ("ENGINEERING BUILD / 0.4", "~/home", "v0.4").
- Vague, inflated or hedging copy: "revolutionary", "seamless", "all-in-one", "cutting-edge", "may help you", "Monitoring active", "Experimental service running".
- Saying the same thing twice (a title plus a subtitle that repeats it).
- Emoji in the interface.

**Colour and surface**
- Purple, indigo or violet anything. No purple-to-blue gradients.
- Gradient backgrounds, glows, coloured shadows, halos, concentric rings, glassmorphism, blur, noise, dithering or ASCII art.
- Many shades and opacities of one colour. Use the fixed palette in section 5 and nothing in between.
- A dark theme forced on everyone. Follow the phone's setting.
- Grey text on dark grey that barely passes contrast.

**Layout and components**
- Cards everywhere, cards inside cards, or every item in its own bordered box. **The default is no card.** Group things with space instead.
- Divider lines between every row. Use space; add one divider only where two groups truly need separating.
- Coloured stripes on the top or left edge of cards.
- Tags, pills and chips scattered as decoration, and badges above headlines.
- Squircles and blobby shapes, and a different corner radius on every element.
- Grids of identical cards with an icon on top, and rows of big statistics ("6,002 samples", "50.02 Hz").
- Generic icons: a shield with a heartbeat line, sparkles, robots, brains, lightning bolts.
- Over-detailed UI: tiny secondary labels, counters, timestamps and status dots that nobody needs.
- Everything centred. Default to start-aligned (left in English, right in Arabic). Centre only the one main action.
- Animation for decoration. Motion only shows a change of state.

## 3. What we do instead

1. **One job per screen.** Each screen gets one headline, one plain sentence and one main action. Anything else is secondary or lives somewhere else.
2. **Hierarchy through size and weight, not boxes.** The most important thing is the biggest thing.
3. **Proximity over borders.** Related items sit close together, and unrelated groups get generous space between them.
4. **One signature element, repeated.** For SOSwitch this is **the switch**: a big, solid, slightly tactile control that shows protection is on. The same shape language (one corner radius, one solid fill, one gentle solid shadow) is reused for the "I need help" and "I'm OK" buttons. Nothing else on screen gets depth or shadow.
5. **Real content, always.** Use real-looking names ("Sara", "Ahmed"), real numbers (998 ambulance, 999 police), and real times. Never ship lorem ipsum, placeholder avatars, fake stats or stock photos.
6. **Write like a person talking to their grandmother.** Write short sentences and use "you". Test each line by asking whether you would say it out loud to her; if not, rewrite it.
   - "You're protected. If you need help, Sara and Ahmed will be told."
   - "Your phone hasn't moved for a while. Are you OK?"
   - "Sara is on her way. About 12 minutes."
7. **People, not machines.** Show the circle's names, initials or real photos, and who is responding. Hide sensors, rates and connection details.
8. **Native and familiar.** Use Android Material 3 behaviour: back button, system sheets, standard dialogs. Override the component styling with our tokens so it doesn't look like a default template.
9. **Accessible by default for older users.** Simple navigation, big text and big, well-spaced touch targets matter most.
   - Body text at least 18 sp, headlines at least 28 sp; respect the phone's font-size setting up to 200%.
   - Main buttons at least 56 dp tall, with at least 12 dp between tappable things.
   - Never rely on colour alone: every status has an icon and a word.
   - WCAG AA contrast or better on every text.
   - Full right-to-left mirroring for Arabic.
   - Forgiving: confirmations for anything that can't be undone, and an easy way back.

## 4. Type

- **One typeface family** for everything, in two weights only: Regular and Bold.
- Candidates to test with real users (pick one and record it here):
  - **Atkinson Hyperlegible** (designed for low-vision readability), with **IBM Plex Sans Arabic** or **Noto Sans Arabic**.
  - **Roboto** (Android's native font) with **Noto Sans Arabic**. It's the safest, most native choice.
- Type scale (sp): 34 display (status headline) · 28 title · 20 large body · 18 body · 16 caption (rare). Nothing smaller on user screens.
- Line height about 1.4× for body text. Default letter-spacing.

**Chosen font:** _________ (decided on ____, by ____)

## 5. Colour: Night Sky (refined)

Colours are named by **job**, not by look. Only these values are allowed.

| Token | Dark | Light | Job |
|---|---|---|---|
| `bg` | `#101418` | `#FAFAF7` | Screen background |
| `surface` | `#1A1F26` | `#FFFFFF` | Sheets and dialogs only |
| `line` | `#2A313A` | `#E3E1DA` | The rare divider or outline |
| `text` | `#ECEFF3` | `#1C1F23` | Headlines and body |
| `text-quiet` | `#A9B2BE` | `#5A6068` | Secondary lines (still AA) |
| `action` | `#6FA8DC` | `#2E6DB4` | The one main action and links |
| `status-ok` | `#5FB58A` | `#2F8A5F` | "You're protected" only |
| `status-warn` | `#E0A84F` | `#A86E14` | "Partly protected" only |
| `status-alert` | `#FF6B5A` | `#D63A2B` | Check-in and alert screens only, never decoration |

Rules:
- One accent per screen. Status colours appear only when they mean that status.
- The alert colour is reserved, so that when someone sees it, it always means "act now".
- Check every pair with a contrast checker before use.

## 6. Shape, space and motion

- **Corner radius:** 12 dp for buttons and the switch, 16 dp for sheets. Nothing else is rounded. No pills.
- **Spacing scale (dp):** 4 · 8 · 16 · 24 · 40 · 64. Use space, not lines, to separate groups.
- **Depth:** only the signature element and main buttons get one solid, soft shadow. Everything else is flat.
- **Motion:** 150–250 ms eases, used only for real changes (switch toggling, check-in countdown, "Sara is on her way" arriving). No parallax, no looping animation, no staggered fade-ins.

## 7. Screens

**Home (protected person)**
1. A small "SOSwitch" wordmark at the top start, in one colour, with a settings icon at the end.
2. **The switch**: a large, solid control showing "Protection is on", with a status icon.
3. One sentence: "If you need help, Sara and Ahmed will be told."
4. "Your circle": names with initials, close together, with no boxes around them.
5. A big "I need help" button pinned at the bottom, held for 2 seconds.

**Check-in ("Are you OK?")**
- The whole screen is the alert colour, so it never looks like any other screen.
- "Are you OK?" in display size.
- Two huge buttons: **I'm OK** and **Get help**.
- The countdown in words: "We'll tell Sara in 45 seconds."
- The same words are spoken aloud.

**Responder alert**
- In this order: who needs help, what happened in one sentence, when it happened.
- Buttons: **I'm going**, **Call her**, **Call 998**.
- Other responders' status underneath.

**Settings → Developer** (team only)
- Sample rates, heartbeats, sensor and Firebase status, build number. Plain text is fine here. **This is the only place engineering data may appear.**

## 8. How we work so it never drifts

1. **Sketch first.** Every new screen starts as a paper or Figma sketch made by a team member. AI tools build *from* the sketch; they never invent the layout.
2. **Study real products, not inspiration boards.** Look at shipped apps (Mobbin, Refero, phones you own), not Dribbble shots.
3. **Use real content from day one.** No lorem ipsum, ever.
4. **Run the slop check before merging any UI change.** Open the screen next to section 2 and tick every item. One failure means it isn't done.
5. **Test with a grandparent.** Could they read it without glasses, find the help button in 3 seconds, and say what the screen means? If not, change the design, not the person.
6. **Update this file.** When the team makes a design decision, write it here with the date. This file is the source of truth.

## 9. Paste this into any AI coding or design request

> Follow DESIGN.md strictly. Build exactly the sketch I give you. Use only the colour tokens, type scale, spacing scale and corner radii in DESIGN.md. Do not add cards, borders, dividers, pills, gradients, glows, shadows (except on the signature switch and main buttons), icons I didn't ask for, ALL CAPS labels, italics, emoji, or engineering data. Write copy in short, warm, plain sentences. If anything isn't specified, ask me instead of choosing a style.
