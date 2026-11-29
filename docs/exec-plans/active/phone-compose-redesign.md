# Phone UI in Compose (after Morphe) + iOS-style car screens

Status: in progress (started 2026-11-29). Decisions by the user on 2026-11-29:

- The phone UI is rewritten in **Jetpack Compose**, following **Morphe Manager** (GPL-3.0, `MorpheApp/morphe-manager`):
  components, motion specs and interaction patterns may be **ported** (credited in `NOTICE` and each file header; no
  Morphe name, logo or branding).
- The car side keeps Views but gets **its own iOS-like design** (settings two-pane, background apps page, overlay
  cards). The desktop, dock and dashboard are out of scope.
- **Phone and car no longer share** the settings screens: the phone gets Compose pages, the car keeps the View
  panels (restyled iOS-like).
- Strings, typography and layout get a review pass in all three languages.

## Morphe patterns to carry over (read from its source 2026-11-29)

- Theme: Material 3 dynamic colour, optional pure black (background / surface / surfaceDim = black), cards on
  `surfaceColorAtElevation(3.dp)`, 1dp outline at low alpha.
- Corners: items 16dp, sections 20dp, connected groups: outer 20dp, inner 4dp, small gap between members.
- Settings rows (`SettingsItem`): 16dp padding, 24dp primary-tinted icon (no tile), title bodyLarge Medium,
  subtitle bodyMedium onSurfaceVariant, trailing forward chevron in primary; `SettingsSwitchItem` = whole row
  toggles, M3 `Switch` with check / close icon in the thumb. Section titles: titleSmall SemiBold onSurfaceVariant.
- Press feedback: scale 0.97 with a medium-bouncy spring, corners shrink to 50% while held, haptic tick
  (`VIRTUAL_KEY`) on clicks.
- Motion: default tween 220ms (short 180ms), dialog enter = fade + scale from 0.95, list placement spring
  (stiffness 400, damping 0.8), expand / shrink vertically + fade for folds, shared Z axis 300ms
  (in 0.8 -> 1, out 1 -> 1.1, fade-out 90ms then fade-in) for opening a deeper screen, predictive back.
- Navigation: main pages in a `HorizontalPager` (swipe between them), a floating glass pill (64dp tall,
  52dp items, 6dp inset) with one indicator that springs to the selected item; back on a side page returns to
  the first page. Content scrolls under the pill (`FloatingBarsLayout` hands the pill height to the content).
- Glass: the pill blurs what scrolls under it (haze), tint 55% over the background; solid fallback.

## Architecture

- `phone/ui/` foundation (ported): `Defaults`, `Animations`, press feedback, shaped interaction,
  `ConnectedShapes`, glass + `FloatingPillBar` + `FloatingBarsLayout`, theme, setting components.
- `phone/PhoneUi.kt`: observable UI model. MainActivity keeps all logic; its view fields become small
  Compose-backed shims (`UiText`, `UiAction`, `UiToggle`) so logic functions keep working, and the screen
  composables read them.
- Screens: Connect (hero, readiness, quick settings), Car (settings list -> phone Compose subpages,
  appearance), Diagnostics (log, tools); setup wizard; dialogs.

## Phases

1. [x] Compose toolchain (compileSdk 35, Compose BOM 2025.04, Kotlin compose plugin 2.0.21), NOTICE / AGENTS.
2. [x] Foundation port (`phone/ui/`: Foundation, Theme, FloatingPillBar + glass (haze 1.6), SettingComponents).
3. [x] Main screen (pager + pill + three pages) on the UI model; MainActivity re-wired, `activity_main.xml` removed. Lint baseline refreshed for the compileSdk 35 `onBackPressed` MissingSuperCall findings (car screens, intentional).
4. [x] Phone settings subpages in Compose (`phone/SettingsPages.kt`, controls in `phone/ui/Controls.kt`): opened in-app on the shared Z axis (`PhoneUiModel.route`), app lists are lazy items, the wallpaper card moved from the Car page into its own subpage. The Android Auto certificate entry still uses the old dialog (phase 5). `SettingsContentActivity` is no longer used by the phone home page; the setup wizard still opens it.
5. [x] Setup wizard and dialogs in Compose (built, not yet checked on the device): `SetupActivity` is Compose (pages slide, progress springs, settings links open the phone subpages inside the guide, dashboard choice has a live preview). `DarkMessageDialog` keeps its API but draws with Compose (`ui/ComposeDialogs`): Morphe sheet on the phone, iOS alert on a car display (chosen by display id). `DisclaimerDialog` and the target car picker (`phone/TargetPicker.kt`) are Compose too. `AutomationActivity` is still the View page.
6. [ ] Copy / typography pass (values, values-b+zh+Hant, values-en).
7. [~] Car side iOS style (built, not yet checked on the bench): `ios_*` system colours (light / dark), `Theme.CarPlaySender.Settings` panel attrs on them, iPad-Settings sidebar (`activity_settings.xml`: large title, coloured icon tiles, blue selected row, detail swap animation), `launcher/settings/Ios.kt` table builder (groups, switches, segmented control, sliders, headers / footers), Dock and Display panels rebuilt with it (`CarPanels.kt`), app lists as one rounded card with inset hairlines and iOS checkmarks / switches / segments, car pickers in iOS sheet colours, car alerts via `ComposeDialogs.CarAlert`, background apps page with a left large title, red "close all" and the edit-mode wiggle. Notification banners were already CarPlay-like. Open: wallpaper panel only recoloured; LetterboxHint cards untouched.
8. [ ] Device check of every screen, AGENTS.md update, remove the View-era phone layout code.
