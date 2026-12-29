By default, there must already be two tasks: the root of all trees, and the root of the main task tree that has the root of all task trees as a category.
By default, a task T’s priority value is 0 if it has no direct parent. If T has or get one, then all the direct children of P share the priority of P, minus what must be taken from descendants of P with pinned priorities.
If T is also one of its ascendants, its priority, if unpinned, is 0.
By default, the priority of T relative to A, one of its ascendants, is the multiplication of the priorities of all the descendants of A up to T. If there are several paths, it is summed for every direct child of A.
By default, a task has the presence ratio target evolution as a constant, which is its priority relative to the root of the main task tree. If it creates an error, it is 0 instead.
By default, a task has the minimum time target evolution as the constant 45 min.