# Elements
Any interval of elements on the calendar is an element, so it shows in a window that a search configuration with nothing in Currently on.

# User Edition
If the user adds A [0, 10], it is a user edit the generated script can't remove. A [0, 10] is outlined in blue.
If the user wants to remove B at [20, 70], under the hood it actually doesn't remove B but places a period x outlined in blue with "x -> no B". The generated script can't remove x [20, 70].
If the user unpins a block outlined in blue, it is not outlined in blue anymore and the generated script can remove it.

When a user edits an interval of an element, it becomes outlined in blue.

# Drag in the calendar
If the user wants to drag an interval of elements, at each now position of the mouse is placed a period that forbids this element where it was before the drag and it now isn't, and everywhere else the held block has been it is simply removing the element except if the same element is supposed to be there independently of the drag.

When the user wants to move an element interval bound, the user can drag the element interval bound. If the user wants to move the whole element interval, they can left-click the block and drag it while keeping the mouse click pressed. But if there is an ambiguity on what to resize or move, a pop-up window P opens showing the list of intervals of elements and bounds of intervals of elements. The drag is not cancelled, as it is done with the default option checked in P.
The search configuration of P enables the display mode “user drag on calendar option”, so each row has a checkbox and an arrow. The arrow shows a pop-up window to specify things even more (e.g. if moving an interval of element, only move a part of it; enable or not sticking to other bounds nearby when dragging etc…).
There can be several kinds of editing in P: drag the top, drag the bottom, drag the right, drag the left, drag the block. If there are several kinds, the user expands the row of the right group and checks the right ones.

**Sorting:**
The groups and the edits in a group are sorted from likely to unlikely of being the one the user wanted:
- bound drag is higher than block drag because the user specifically clicked on a bound,
- from highest to lowest in the z axis,
- the drag that is closer to the click position is more likely to be the wanted one,
...

The edits that could have been there if the click position was a little bit different are in a group below, which shows the same tree structure once expanded.

The top option is the one that is selected by default.

If the scheduler constraints induce that if one option is checked, then some other must be checked, then they are checked automatically as well. If it means there is no ambiguity, P doesn’t show up.
If there is still an ambiguity between one single bound drag and some block drags, then there is no P to show, and the drag happens right away.

When the user checks or unchecks in P, the drag the user did is rewritten in history (even the history units) to match P.

**Paused drag:** When dragging something, the user can hit Ctrl, which stops the drag and shows a little message on the calendar (not on a new window) saying that the drag is paused. If there was already a paused drag, the previous one looses this message. When the user hits Ctrl again, or clicks on the paused drag message, the mouse teleports to where it was when the drag was paused, and the drag resumes. If the drag resumes, but the user isn't clicking on the mouse, then the drag stops when the user clicks. If the drag resumes while the user is pressing on the mouse click, the drag stops when the click is released as usual.

Since mode rules win over user edits, if there is mode A → no B and the user is dragging a B block over the now line, When moving the block B fills the block except the exact now point. When the user stops the drag and places the block over the now line, the now line slowly eats the block while going forward.

# Width sharing
A task P present that is in the categories list of another task C present in equal or more percentage than P doesn't have a block on the calendar (even if scheduled).
When there is task A and task B with $p_b + p_a \le 1$, then they both share the width of the calendar column with their respective presence percentage, without overlapping one another, stacking from the left.

If $p_b + p_a \gt 1$, then they both starts on the left side, and the smaller one S (or one of them if there is a tie) is placed above the other one B in the z axis, starting below the title of B and ending a bit before the end of the B (or before if S is scheduled to end before).
For example, A 60% at [0, 30] and B 50% at [10, 20]. At [10, 20], A is visually cut by the start and end of the B block.

If there is A 50%, B 50%, C 50%, a pair must be chosen to share the width by stacking, and one of them is placed on the first one over the z axis. With D 50% added, two pairs stacked horizontally, etc...

A block placed below another in the z axis doesn't modify the color of the one above. Every block has opacity 100%.

# User actions on devices
User actions on devices of the account are shown as little horizontal lines on the left border of the calendar column inside of it.

# Lock calendar window
Pressing space when the window with a tab that has the calendar is in focus and no input field can intercept it, locks the calendar view to the "now line".

# Colors
Everything that must appear over a background that has the color of a task must get the color that is the best possible color to be readable over this background.