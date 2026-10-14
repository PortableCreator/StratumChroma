Segmented controls pick one of two to four exclusive modes that change what is built.

## Instances
- **Secondary image placement**: Merge on front | Back face. Merge composites side B over side A before color reduction; Back face puts side B on the reverse of the slab.
- **Mirror** (shown only when placement is Back face): None | Horizontal | Vertical. Horizontal flips side B left-to-right so it reads correctly when the print is turned over sideways; Vertical when it's flipped top-to-bottom. Default Horizontal.

## Variants
- `sp-seg`: selected segment in `side-a`. Use for settings about the primary image.
- `sp-seg sp-seg--b`: selected segment in `side-b`. Use for every setting that only affects the secondary image.

## Behaviour
Buttons with `aria-pressed`; arrow keys move selection. Labels are words; an optional 14px icon leads. Never more than four segments; use a dropdown beyond that.
