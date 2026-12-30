By default, every row, with some exceptions like the search bar row, have an expansion button that shows under them or in a pop-up window rows that are its children in the minimum-node DAG over the list "category" of the row.

Every element in the DAG must have all the elements in its "category" list to be in its ascendants.

Each time a change can alter what would be the minimum-node DAG, a program tries to find the configuration for the minimum-node DAG that is possible with relative priority, while maximizing absolute priority of each element. To keep a lightweight app, it doesn't need to completely reach those optimization goals. Minimizing nodes has a higher priority than maximizing absolute priorities. The user can also launch a new calculation round. That means that an element can get different parents depending on the current DAG.

An element can appear several times in the category tree.

**The category sub-list:** An element in a "category sub-list" appear with all the other elements of this set as siblings, and only them, for the category DAG. An element can't appear in several category sub-list.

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

For this, the user will create the 6 tasks, add to 5 of them the priority relative to the root of the main task tree, add those categories:
task: categories
A: main tree
B: main tree
C: main tree
D: main tree
E: main tree
F: A, D
Then select the two category sub-lists below for the category DAG.
- A, B, C
- E, D

## Buttons in the left-side menu

The Life context button shows a window W, and in the search configuration of W, in Currently on, it says the expansion buttons show the children under the parent in the same list with a right offset, and that the tree is the minimum-node category DAG, updated each time data about this DAG changes.
The Task trees button does the same thing, but instead of starting with the element "context", it starts with the root of all task trees.

# Default values

By default, there must already be two tasks: the root of all trees, and the root of the main task tree that has the root of all task trees as a category.
By default, a task T’s priority value is 0 if it has no direct parent. If T has or get one, then all the direct children of P share the priority of P, minus what must be taken from descendants of P with pinned priorities. The relative priority values can change if the current DAG changes, as long as it is not pinned.
By default, the priority of T relative to A, one of its ascendants, is the multiplication of the priorities of all the descendants of A up to T, relative to the direct ascendant. If there are several paths, it is summed for every direct child of A.
By default, a task has the presence ratio target evolution as a constant, which is its priority relative to the root of the main task tree. If it creates an error, it is 0 instead.
By default, a task has the minimum time target evolution as the constant 45 min.