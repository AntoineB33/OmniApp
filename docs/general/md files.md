Every md element must have its md content in an md file in the device, and the are all in the same folder.

Two md element can have the same name, but the names of their md files in the device must be different (by adding a number at the end, starting with 2). The name of the file is synced with the name of the corresponding md element.
The app creates a DAG where each node is a category with a list of md files, assembled so that the number of nodes is a small as possible (without using significant CPU). An md file can appear only once.

The md file also contains lists at the end of the md text:
- all the categories of this file, from the root to file in the minimum-node DAG,
- the names of all the files that have a link to this file,
- the names of all the files that are its siblings in an app,
- the names of all the files that are its children in an app,
- the names of all the files that are its parent in an app,
- the names of all the files that are its siblings in a category DAG,
- the names of all the files that are its children in a category DAG.
- the names of all the files that are its parent in a category DAG,

If a list is empty, it doesn't appear in the result.

In the actions of an md file, the user can summon a Claude Code terminal set up with the directory of this folder. In the configuration of this session, the names of the md file(s) involved are given.