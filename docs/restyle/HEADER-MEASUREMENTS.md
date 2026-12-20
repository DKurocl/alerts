# Right-side actions in Alerts

Review on 2026-12-20 against Alerts v260. The v261 comparison below records the original reference. After trying the small size, the owner requested an intermediate size across all four root pages.

## Reference choice

[Measured] Google Maps 26.14.09.891313448 on an Android 17 emulator has adjacent Share and Close circles at the right of a dropped pin's expanded heading. They also appear in the partial sheet. This supplies a Share example with a second action beside it. The second action differs from the Alerts menu. Google Messages (Call and More), Contacts (Edit and Contact settings) and the Settings All apps page (Search and More) used bare actions here. Those examples do not establish a circle diameter.

[Inferred] The Maps pair is a candidate for this style of header. It does not establish a universal Google standard or change the kit by majority vote.

## Geometry

[Measured] The same virtual device ran at 1344 x 2992 px and 480 dpi. All measurements below are from light mode. Pixels are read at native resolution. Circles and glyphs use half contrast relative to the adjacent flat colour. UI Automator supplies the bounds of the outer action nodes. [Computed] Divide pixels by 3 for dp. The gap is measured between the visible circles. The margin ends at the screen edge.

| Quantity | Alerts v260 layout | Google Maps | Alerts v261 signed |
| --- | ---: | ---: | ---: |
| Visible diameter | 144 px / 48 dp | 96 px / 32 dp | 96 px / 32 dp |
| Action bounds | 48 x 48 dp | 48 x 48 dp | 48 x 48 dp |
| Horizontal centres from left | 1056, 1224 px | 1092, 1236 px | 1092, 1236 px |
| Distance between centres | 56 dp | 48 dp | 48 dp |
| Clear gap | 8 dp | 16 dp | 16 dp |
| Visible right margin | 16 dp | 20 dp | 20 dp |
| Share glyph ink | 54 x 60 px | 40 x 44 px | 40 x 44 px |

[Computed] Align the first button by centre, then compare the Share foreground masks inside a 60 px square at the midpoint of the local mean RGB intensity range. Intersection over union is 95.98%. The two marks occupy the same bounds. The paths and colours differ.

[Code] In v260 HeaderAction drew a 48 dp tonal button with a 24 dp symbol. The signed v261 build uses a 32 dp disc and an 18 dp family symbol centred in each 48 dp button, with a 12 dp end inset and zero additional space between hit areas. This reproduces the measured Share extent. The original Maps font size is unknown. The [Android accessibility guide](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) covers the distinction between visible and interactive sizes.

## Reproduction

- Run `adb shell wm size` and `adb shell wm density`. In Google Maps, long press the offline map, then expand the dropped pin sheet. Capture with `adb exec-out screencap -p` and `adb exec-out uiautomator dump /dev/tty`.
- Repeat on Now, Power and Classes with the signed Alerts v260 APK. The offline Map without a civil reading shows only More. Supply a synthetic civil reading to the unchanged v260 Map layout in a disposable debug build to expose Share. Use the same reading in the preview. No external report feed is needed.
- [Measured] On the preview Map, `adb shell input tap 1299 168` opened More from 15 px outside the visible disc. The right edge of the action node was x = 1308 px. Back returned to Map. Also inspected the Alerts map in dark mode. Maps remained light on this device.
- [Code] The bundled Design Lab Home sample uses the same header. The kit test `LosslessPartTest.headerActionsKeepFullTargetsAroundCompactDiscs` checks the disc edges, hit areas and taps across the gap in both palettes.
- [Measured] The integrated debug APK on the same emulator exposed 48 dp action bounds. Taps 5 dp outside the visible Settings and More discs opened the intended pages or menu.
- [Measured] Installed the [signed v261 build](https://github.com/DKurocl/alerts/actions/runs/50640629588) over signed v260. The first install time stayed the same. On Now, Map, Power and Classes the visible circles were 96 px wide and each action had 144 x 144 px bounds. The Power and Classes Share glyphs measured 40 x 44 px. [Computed] Both shared 502 of 523 pixels in the union with the Google Maps Share mask, as in the preview.
- [Measured] In the signed offline app, the Map menu and Power statistics opened. Tapping the left padding of More at x = 1173 px, y = 168 px opened the Map menu in dark mode at 200% font scale. The offline Map only exposed More. The CI gallery showed the pair with sample alert data.
- [Known gaps] No physical Pixel measurement. The shared screenshots stay outside the public repository.


## Intermediate size

[Computed] The midpoint between the 48 dp disc in v260 and the 32 dp disc in v261 is 40 dp. [Design] Use a 22 dp family symbol, the same disc diameter as Back and the v261 button centres. [Computed] Adjacent 48 dp hit regions leave an 8 dp visible gap and the 12 dp inset gives a 16 dp visible right margin. This adapts the reference to the owner's preference.


[Measured] The owner-signed v262 APK was installed over v261 on the Android 17 emulator using adb install -r. At 480 dpi the eight visible discs across Now, Map, Power and Classes were each 120 px wide. The UI Automator action rectangles were 144 x 144 px. The Share foreground measured 49 x 54 px on Power and Classes. [Computed] These correspond to a 40 dp disc and 48 dp action at the tested density. The 24 px gap and 48 px margin correspond to 8 dp and 16 dp. No measurement was taken on a physical Pixel for this build.
