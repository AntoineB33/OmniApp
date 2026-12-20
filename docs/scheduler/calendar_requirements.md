Any interval of element can be associated with a category.
 
If the user adds A [0, 10], it is a user edit the generated script can't remove. A [0, 10] is outlined in blue.
If the user wants to remove B at [20, 70], under the hood it actually doesn't remove B but places a period x outlined in blue with "x -> no B". The generated script can't remove x [20, 70].
If the user unpins a block outlined in blue, it is not outlined in blue anymore and the generated script can remove it.
If the user wants to drag A from [0, 10] with the mouse, then each new position of the mouse under the hood actually removes A and place x where A no longer is, and places A in the new position. The real business logic can be different to be more optimized, but the result must be equivalent.

When a user edits an interval of an element, it becomes outlined in blue.
