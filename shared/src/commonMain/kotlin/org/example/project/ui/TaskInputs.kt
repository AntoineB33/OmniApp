package org.example.project.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.domain.TaskInputDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

@Composable
internal fun TaskInputFields(
    values: Map<String, Int>,
    onChange: (String, Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((name, value) in values.entries.sortedBy { it.key }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$name: $value", style = MaterialTheme.typography.labelSmall)
                IconButton(
                    onClick = { onChange(name, value + 1) },
                    enabled = value < TaskInputDomain.MAX_VALUE,
                    modifier = Modifier.semantics { contentDescription = "Increase $name" },
                ) {
                    Text("↑")
                }
                IconButton(
                    onClick = { onChange(name, value - 1) },
                    enabled = value > TaskInputDomain.MIN_VALUE,
                    modifier = Modifier.semantics { contentDescription = "Decrease $name" },
                ) {
                    Text("↓")
                }
            }
        }
    }
}

@Composable
internal fun TaskInputsEditor(
    state: SchedulerState,
    taskIds: List<TaskId>,
    onIntent: (SchedulerIntent) -> Unit,
) {
    val tasks = taskIds.distinct().mapNotNull(state.tasks::get)
    var draftName by remember(taskIds) { mutableStateOf("") }
    val normalized = TaskInputDomain.normalizedName(draftName)
    val nameProblem = TaskInputDomain.nameProblem(draftName)
    val alreadyUsed = tasks.any { normalized in it.inputValues }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (task in tasks) {
            if (tasks.size > 1) NoteText(task.title.ifBlank { "Untitled task" })
            for ((name, value) in task.inputValues.entries.sortedBy { it.key }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TaskInputFields(mapOf(name to value)) { input, next ->
                        onIntent(SchedulerIntent.SetTaskInput(listOf(task.id), input, next))
                    }
                    FrameButton("Remove") {
                        onIntent(SchedulerIntent.SetTaskInput(listOf(task.id), name, null))
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = draftName,
                onValueChange = { draftName = it },
                singleLine = true,
                label = { Text("New integer input") },
                modifier = Modifier.weight(1f),
            )
            FrameButton(
                "Add input",
                enabled = tasks.isNotEmpty() && nameProblem == null && !alreadyUsed,
            ) {
                for (task in tasks) onIntent(SchedulerIntent.SetTaskInput(listOf(task.id), normalized, TaskInputDomain.MIN_VALUE))
                draftName = ""
            }
        }
        when {
            nameProblem != null && draftName.isNotBlank() -> NoteText(nameProblem, color = MaterialTheme.colorScheme.error)
            alreadyUsed -> NoteText("That input already exists on one of these tasks", color = MaterialTheme.colorScheme.error)
        }
        if (tasks.isEmpty()) NoteText("No task is selected")
    }
}
