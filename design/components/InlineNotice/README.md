Inline notices explain a state in place, next to the control it affects.

## Tones
- `sp-notice--warning`: recoverable or explanatory. Depth disabled by back-face placement; islands smaller than the nozzle.
- `sp-notice--danger` (`role="alert"`): an action failed. Import or export error, non-manifold mesh.
- `sp-notice--success`: export finished, with file name, body count and size.
- `sp-notice--progress` (`role="status"`): file work still running (#231): "Adding 3 images…", "Opening x.scproj…", "Saving x.scproj…". The sentence alone in `ink`, no icon and no lead word; the outcome's notice replaces it.

## Rules
- Always icon + bold lead word(s) (progress excepted) in the tone color + plain sentence in `ink`. The tone color is never the only signal.
- Say what happened, then what to do.
- Place directly above the control group it concerns. No toasts or modal alerts for these.

## Consumer provides
tone, lead, message.
