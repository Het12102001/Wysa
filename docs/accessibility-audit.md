# Accessibility audit

Review criteria include keyboard navigation, visible focus, form labeling, programmatic status, dialog focus, chart alternatives, reflow, contrast, and reduced motion. The comparison uses WCAG 2.2 AA guidance and the application in Chrome. [WCAG 2.2](https://www.w3.org/TR/WCAG22/)

The shared workspace now has a visible-on-focus skip link and a focusable main region. The verification page moves focus to the result heading and exposes errors in a live region. The account and administrative dialogs use native controls. The admin navigation includes its own skip link. Styles respect reduced motion, and the mood and admin charts expose text values. The main error page provides a labeled route back home.

The Chrome journey supports an optional local axe script with `-AxeScript` and saves rule identifiers, impact, and selectors to `accessibility.json` beside synthetic screenshots. It checks reflow at 360, 390, 768, 1024, and 1440 px on the dashboard, report, and settings routes. Native keyboard activation of the notification bell and admin funnel is exercised separately. Screen-reader user testing and a complete manual contrast and zoom assessment remain before formal accessibility sign-off.

Axe-core 4.14.1 reported zero violations on the 12 inspected user page states in the local production bundle. The report covered landing, registration, login, onboarding, dashboard, mood tracking, email verification, chat with insights, notification center, both reports, and settings. The dashboard, monthly report, and settings had no page-level horizontal overflow at the five target widths.

The admin pass found insufficient text contrast for the counts in the retention heatmap. Darkening those labels resolved the finding. The rerun reported zero violations across six admin page states, including retention and the mobile overview.
