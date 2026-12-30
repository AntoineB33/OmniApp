Every md element must have its md content in an md file in the device, and the are all in the same folder.

Two md element can have the same name, but the names of their md files in the device must be different (by adding a number at the end, starting with 2). The name of the file is synced with the name of the corresponding md element.

The md file also contains lists at the end of the md text:
- the names of all the files that have a link to this file,
- the names of all the files that appear in its "associations" list,
- the names of all the files that have this md element in their "associations" list,
- the names of all the files that are its siblings,
- the names of all the files that are its children,
- the names of all the files that are its parents.

If a list is empty, it doesn't appear in the result.

In the actions of an md file, the user can summon a Claude Code terminal set up with the directory of this folder. In the configuration of this session, the names of the md file(s) involved are given.