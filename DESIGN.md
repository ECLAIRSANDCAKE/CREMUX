# Crémux design rules

One look across every screen. Use the tokens in `app/src/main/res/values/dimens.xml` and the
theme colors (`?attr/tx_*`); never hard-code numbers or hex colors.

| Thing | Rule |
|---|---|
| Corner radius | `radius_sm` 14 (icon tiles) · `radius_md` 18 (cards, buttons, inputs, tiles) · `radius_lg` 28 (dialogs, nav, pills, chips) |
| Screen padding | 16dp sides |
| Card | `bg_card` (XML) / `UiKit.step` (code), 16dp padding, 12dp gap between cards |
| Primary button | `ripple_btn_primary`, 52dp for the main action, 46dp regular, 40dp compact, bold text |
| Secondary button | `ripple_btn_tonal`, same heights, bold text |
| Type scale | 11 caption · 13 secondary · 15 body/button · 17 card title · 20 header · 28 display |
| Header | `partial_header` on every inner screen |
| Colors | only `?attr/tx_*` (themed, AMOLED-aware); green = ready, orange = needs attention, red = error |
| Flows | long tasks are step-by-step wizards (see REAPER): one step on screen, Back + Continue below |
