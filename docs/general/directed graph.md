# Definition
In the directed graphs of elements, each node has only one parent and can be any element.
Every element in the "category" list of a node must appear among its ascendants.
Every element in the "anti-category" list of a node must not appear among its ascendants.
Every element in the "sub" list of a node must appear among its descendants.
Every element in the "anti-sub" list of a node must not appear among its descendants.
Every element in the "direct parents" list of an element must appear among its direct parents.
Every element in the "direct children" list of a node must appear among its direct children.
A "sub-list" associated to nodes P means that any branch from a node P has at one point this exact sub-list, with no other elements in the sub-list. This "sub-list" can have a "forbidden mid-node" list, which gives all the children that must not appear between P and the sub-list, the one as close as possible to P, in any branch from P.
In those rules above, a node can be referenced by elements, but can also have lists for ascendants or descendant it must or must not have, or other characteristics.
For every element, all the places in the graph it can take will have it present there, starting from first layers.
The children and parents of an element are given by this graph. An element can have different children from different apparition in the graph.

Every row, with some exceptions like the search bar row, have an expansion button that shows their children under them or in a pop-up window.

Any element can define whether its "category" or "sub" lists show all the ascendants/descendants allowed or not, or if the only other elements allowed are elements that match characteristics.

# Task trees default values
By default, there must already be two tasks:
- the root of all trees, with empty category list and no other ascendant is allowed,
- the root of the main task tree, with the root of all task trees defined as "direct parent".
When creating an element, it has an option checked by default saying that the element allows no other descendants than its "sub" list and those that need to be its descendant.
By default, a task T’s priority value is 0 if it has no parent. If T has or get one, then all the direct children of P share the priority of P, minus what must be taken from descendants of P with pinned priorities. The relative priority values can change if the current graph changes, as long as it is not pinned.
By default, the priority of T relative to A, one of its ascendants, is the multiplication of the priorities of all the descendants of A up to T, relative to the direct ascendant. If there are several paths, it is summed for every direct child of A.
By default, a task has the presence ratio target evolution as a constant, which is its priority relative to the root of the main task tree. If it creates an error, it is 0 instead.
By default, a task has the minimum time target evolution as the constant 45 min.

# Graph optimization
The program has optimization goals for each graph:
- minimize the number of node (not counting those repeated because of a loop),
- maximize the priority value of every element,
- minimize the level of every element.
The one above absolutely wins over the one below.
Each time there is a change in the data involved in the optimization computation for a graph, or when the user wants, a new calculation is launched to find the graph with the best optimization score. Each launch has a limit of time and resources, to keep the app lightweight and to not use CPU for little gain.
When the program finds an alternative that has a tie with the current one, the current graph doesn't change.
If it is better, it replaces the current one. If it is not launched by the user and the current one is still valid, the better graph replaces the current one only when it would not change anything displayed in an opened window, ignoring the scrolling states. It also updates the md files in the devices.

## Example
A new user wants:

title: priority relative to the root of the main task tree
A: 0.4
B: 0.3
C: 0.3
D: 0.5
F: 0.1

D → (A or B or C) and no E
E → A or B or C
A → no (B or C)
B → no C
F → A and D

For this, the user will create the 6 tasks, add to 5 of them the priority relative to the root of the main task tree, add A and D to the category list of F, then make the two following sub-lists:
- A, B, C, associated to the root of the main task tree
- E, D, associated to the root of the main task tree
