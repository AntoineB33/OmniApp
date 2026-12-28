# UI components
The UI of the app is composed of rows (also called elements) and windows (also called search windows) that display those rows.

# types of windows
A window that isn't associated to a tab in the system tray of the app is a pop-up window.
Other than this, every window is an instance of the same code, with their own attributes. The system tray in the app is actually a row in a window.

# window attributes
Every window is associated to two other search windows embedded on its right side, making it three sections: the search result section (the rows of the window), the action section, and the added elements list section.
Every window has a header top, shown or hidden.
Every window is associated to another search window called its search configuration window.
Every window is resizable and movable.
Every list has a vertical scrollbar when not every row can fit.
**Characteristics of some windows:**
- The info bubble:
    - it is the only window that can't be touched or hovered over. If the info bubble is too slow to follow the mouse, and the mouse reaches it, the clicks and hovering behave like the info bubble doesn't exist.
    - no scrollbar, because the window can't be hovered over,
    - a style very space-optimized.
- The left-side menu and system tray:
    - different styles,
    - has no header, no sections, and its background right-click menu doesn't have the options to show them.
    - doesn't have a tab in the system tray, but is not a pop-up window.
    - not resizable from draging the sides
- The left-side menu:
    - button on its top right outside of the window to hide the window.

# Right-click menus
From the right-click menu of the header of the window, the user can find the options to show or hide the sections, the section headers or the window header, and a tree structure to get those options for the windows of the other sections of the window. The options for the windows that are hidden are not shown.
If the window has margins between the rows and the window sides or between the rows, a right-click on the background gives the same right click menu.

# Row attributes
A row has an id and can show buttons of different kinds, check boxes, input fields, texts, images, graphs...
A row can vary in height, from standard row height to higher.
The same row id can be displayed in several search windows at the same time.
Some rows are search configuration elements. If the window of the row is the search configuration window of another window A, then the state of the search configuration row defines the search configuration of A. The state of a search configuration row is the state of its check-boxes, buttons and input fields. Thus, two search configuration rows with the same id in two different search windows can have a different state. A search configuration can filter, sort, change the display of the rows, change what happens when they are selected, double-clicked, right-clicked, add horizontal-line separators etc...
Example of a search configuration: every element that have an ordered list of row children with an expansion button set to expanded will have them showing beneath them, each shifted to the right more than the expanded row, and the parent of the highest row that has its upper bound at or under the upper bound of the scrolling window is frozen at the top in standard row height.
Whether expanded result rows show their task subtrees or linked element children is itself a setting in that window's search configuration, shared by every caller and sections (contexts of window apparition).



# Caller
A button/input field/right-click can summon a window. When a caller opens a pop-up window, the pop-up window must be sticking to the row of the caller (or the right-click position or follows the mouse), but, from biggest to lowest priority:
- hiding as little as possible the row of the caller,
- as close as possible to the caller,
- hiding as little as possible the rows at the same level as the caller's row in the same rows list, and if it hides them, it must hide as much as possible on the right,
- as far away as possible from the bottom right (this one can be activated or not via a swith button by default in the left-side menu of "task scheduler"),
- where the pop-up window has to reduce its size as little as possible. It must never be hidden by the sides of the app.
The hover bubble does it but only once when appearing, then it keeps the same position and size relative to the mouse position.
When a caller supplies its text as the pop-up's search query, the search bar remains editable and edits to it update that text.
There is a button called the search configuration button. It is a button that opens the search configuration window associated to the window of its row.
The caller defines the search configuration of the window it summons and other attributes. The user can change it.

# Sections
When a window is one of the two other sections of a window, the section defines its search configuration. For example, in the default search configuration of a window A that is the added elements list section of the window W, we can find the filter for only the rows the user added from W, and a search bar row at the top.

# Added elements list section
When a row in the search result section of the window W gets selected, it gets added in the added elements list section of W, in "transparent" mode if it was not already added manually (e.g. via the right-click menu option "add").

# User search navigation
On the app, the user can get any row they want, displayed the way they want, very easily.
A new user would find out how to do it easily thanks to search configurations that produce a very intuitive navigation.

# User edit errors
When a user change gives an error, the direct parent row P of the row A the user used to do this change goes red, shows an error message, a more detailed error message in its hover bubble, and the user’s change isn’t really applied but still displayed like it is until A gets hidden again.

# Elements
Every element has the list "categories" that can contain any element. A list shows all the elements that have this element as a category. The user can add other lists, rename them, remove them, change their order.
The action section of the element can be customized directly from it, instead of having to go to its search configuration, currently on, select the search configuration row, show the action section, and finally customize.

# Pop-up windows
The pop-up window must never be bigger than its list.
If the number of rows in the pop-up changes, the size is adjusted, but doesn't move, except if it is impossible otherwise (e.g. the pop-up is sticking to the caller by its bottom).

# Row selection
A row stops being selected if the user:
- clicks on the same section but not in a row,
- left-clicks on another row in the same section.

# Tree navigation
A row can have an expansion arrow to navigate in a tree structure. Depending on the search configuration, expanding can display the sub-list under the row with an offset to the right, or show them in a pop-up window. Depending on the search configuration, the sub-list can be the elements in the "children" list of the parent, or the children regarding the minimum-node category DAG.

When there is a large list of elements, it can be hard to place them correctly in a tree: select the shape in the first level, then the color, then the size, or maybe in another order? With the minimum-node DAG, the app chooses the order itself thanks to the categories the user give each element. If the user wants another order, they can change it in the search configuration.

The minimum-node DAG is calculated according to q, so it is never significant in CPU usage, every time the data to calculate it changes.