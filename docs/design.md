# Design system

The look follows Cloudflare's dashboard: neutral surfaces, hairline borders, small radii,
orange for the brand and blue for links. The code lives in `ui/theme/` and `ui/`.

## Colour

| Token | Light | Dark | Use |
| --- | --- | --- | --- |
| `Brand` | `#F6821F` | `#F6821F` | Filled primary button, active tab bar, CPU chart |
| `BrandText` | `#B04A00` | `#FF9D4D` | Orange text and icons |
| `Accent` | `#0051C3` | `#7FB2FF` | Links, switches, focus, meters |
| `Ink` | `#F6F6F6` | `#121212` | Page, and recessed fields |
| `Surface` | `#FFFFFF` | `#1C1C1C` | Panels and the bottom bar |
| `SurfaceRaised` | `#F0F0F0` | `#292929` | Tracks and disabled buttons |
| `Line` | `#DEDEDE` | `#363636` | Borders and dividers |
| `Success` `Warning` `Danger` | | | Status only |

Never set text in `Brand`: it fails contrast on white. Use `BrandText`.

## Type and icons

Geist for text, Geist Mono for commands, paths and logs. Both are bundled in three and two
weights, so use only Regular, Medium and SemiBold (`GeistMono`: Regular and Medium).

Icons are Lucide, as vectors in `ui/icons/Lucide.kt`. Only the ones in use are bundled; the file
says how to add another.

## Scrolling

Every vertical scroller uses `BlurScrollColumn` or `BlurLazyColumn`, which wrap
`ProgressiveBlur`. The edge shows only while there is more content on that side. Pass
`background` when the scroller does not sit on `Ink`, for example `Overlay` in a dialog.

The blur is real on Android 12 and newer. Android 10 and 11 draw a fade in the same shape.

## Shape

Controls use an 8 dp radius (`ControlShape`), panels 10 dp (`CardShape`). Depth comes from
borders, not shadows.

## Buttons

- `AppButton` with `PRIMARY` is the one main action in a panel.
- `SECONDARY` is everything else that deserves a button.
- `DANGER` stops or deletes something.
- `AppTextButton` is an inline action. Use `alignLabelStart()` when it opens a row.

## Motion

Tokens are in `theme/Motion.kt`.

- Every button scales to 0.97 while pressed (140 ms).
- Switching tabs is not animated, because it happens too often.
- Settings slides in from the side its icon is on (260 ms) and leaves faster (200 ms).
- Logs expand in 220 ms and collapse in 160 ms.
- Everything that enters uses ease-out. Nothing uses ease-in.
- Android's **Remove animations** setting turns all of it off.

## App icon

<img src="assets/icon.png" alt="Mobile Server icon" width="96">

A phone holding three rack units, white on `Brand`. The adaptive icon is
`res/drawable/ic_launcher_foreground.xml` on `ic_launcher_background.xml`; the same drawing is
the monochrome icon for themed launchers. `docs/assets/icon.svg` is a copy for the web, and
`docs/assets/banner.png` and `docs/assets/screens.png` are made from the screenshots in
`docs/screenshots/`.
