By default, there must already be two tasks: the root of all trees, and the root of the main task tree that has the root of all task trees as a category.
By default, a task’s priority value is 0 if created without any parent task. If this task T is then added in the sub-list of another task P, then all the task children of P that don’t have a pinned priority relative to P share equivalently the rest of the priority relative to P.
If T is also one of its ascendants, its priority, if unpinned, is 0.
By default, the priority of T relative to A, one of its ascendants, is the multiplication of the priorities of all the descendants of A up to T. If there are several paths, it is summed for every direct child of A.
By default, a task has the presence ratio target evolution as a constant, which is its priority relative to the root of the main task tree. If it creates an error, it is 0 instead.
By default, a task has the minimum time target evolution as the constant 45 min.