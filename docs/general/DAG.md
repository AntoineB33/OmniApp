

# Category tree

An element can appear several times in the category tree.

**The category sub-list:** An element in a "category sub-list" appear with all the other elements of this set as siblings, and only them, for the category DAG. An element can't appear in several category sub-list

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