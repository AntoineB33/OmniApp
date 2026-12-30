# Definition
Any element can have any element in its "category" list. This list allows having directed graphs, where each node is an element, and every element in the "category" list of a node must appear among its ascendants.
The graph can be cyclic. An element can appear several times in it, each time with only one parent.
The children and parents of an element are from this graph. The parents are the parents of all the apparition of the element in the graph. The children are the same for every apparition.

Every row, with some exceptions like the search bar row, have an expansion button that shows their children under them or in a pop-up window.

**The sub-list:** The user can select some elements to be in the same sub-list, meaning that the direct parent of one is the direct parent of the others.

**The anti-category list:** This is the list of categories the element must not have among its ascendants.

**Direct parent:** To define a direct parent.


# Task trees default values
By default, there must already be two tasks: the root of all trees, and the root of the main task tree that has the root of all task trees as a category.
If 
By default, a task T’s priority value is 0 if it has no parent. If T has or get one, then all the direct children of P share the priority of P, minus what must be taken from descendants of P with pinned priorities. The relative priority values can change if the current graph changes, as long as it is not pinned.
By default, the priority of T relative to A, one of its ascendants, is the multiplication of the priorities of all the descendants of A up to T, relative to the direct ascendant. If there are several paths, it is summed for every direct child of A.
By default, a task has the presence ratio target evolution as a constant, which is its priority relative to the root of the main task tree. If it creates an error, it is 0 instead.
By default, a task has the minimum time target evolution as the constant 45 min.

# Graph optimization
The program has optimization goals for each graph:
- minimize the number of node,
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

For this, the user will create the 6 tasks, add to 5 of them the priority relative to the root of the main task tree, add those categories:
task: categories
A: main tree
B: main tree
C: main tree
D: main tree
E: main tree
F: A, D
Then select the two category sub-lists below.
- A, B, C
- E, D
