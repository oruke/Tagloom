package com.oruke.tagloom.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.exchange.TagloomSchemaExchangeBundle
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.workspace.LinkNoteSchemas
import com.oruke.tagloom.core.workspace.PresetNoteTypeBundle
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.PropertyDefinitionDestination
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.applyFreePropertyOption
import com.oruke.tagloom.editor.bindPropertyToTag
import com.oruke.tagloom.editor.canNavigateBack
import com.oruke.tagloom.editor.canNavigateForward
import com.oruke.tagloom.editor.canRedo
import com.oruke.tagloom.editor.canUndo
import com.oruke.tagloom.editor.createDocumentWithSupertag
import com.oruke.tagloom.editor.createTagDefinitionDraft
import com.oruke.tagloom.editor.movePinnedDocument
import com.oruke.tagloom.editor.navigateBack
import com.oruke.tagloom.editor.navigateForward
import com.oruke.tagloom.editor.planFreePropertyOption
import com.oruke.tagloom.editor.redo
import com.oruke.tagloom.editor.search.NoteSearchState
import com.oruke.tagloom.editor.setAppliedObjectType
import com.oruke.tagloom.editor.setPropertyAttached
import com.oruke.tagloom.editor.togglePinDocument
import com.oruke.tagloom.editor.undo
import com.oruke.tagloom.editor.upsertPropertyDefinition
import com.oruke.tagloom.editor.upsertTagDefinition
import com.oruke.tagloom.platform.DocumentExportFormat
import com.oruke.tagloom.platform.DocumentExportRequest
import com.oruke.tagloom.platform.DocumentFileGateway
import com.oruke.tagloom.platform.WorkspaceStorageMode
import com.oruke.tagloom.ui.search.handleNoteSearchKeyEvent
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染单左栏导航、中央页面（编辑器 / 全部笔记 / 全屏 Agent）与右侧 Agent 伴随分栏组成的 Tagloom 工作区。
 */
@Composable
internal fun TagloomWorkspaceScreen(
    state: TagloomEditorState,
    supertagController: WorkspaceSupertagController? = null,
    exchangeController: WorkspaceExchangeController? = null,
    databaseController: DatabaseEditorController? = null,
    documentFileGateway: DocumentFileGateway? = null,
    onSaveRequest: () -> Unit = {},
    onWorkspaceMenuRequest: (() -> Unit)? = null,
    onSaveTagDefinition: ((TagDefinition, Boolean) -> Unit)? = null,
    onSavePropertyDefinition: ((PropertyDefinition, PropertyDefinitionDestination) -> Unit)? = null,
    onCreatePropertyOption: ((PropertyId, String) -> Unit)? = null,
    saving: Boolean = false,
    modifier: Modifier = Modifier,
    searchMenu: (@Composable () -> Unit)? = null,
    workspaceMenu: (@Composable () -> Unit)? = null,
    settingsContent: (@Composable (() -> Unit) -> Unit)? = null,
    onRequestAgentSettings: (() -> Unit)? = null,
    onLockWorkspace: (() -> Unit)? = null,
    storageMode: WorkspaceStorageMode = WorkspaceStorageMode.LOCAL,
) {
    val linkController = LocalWorkspaceLinks.current
    val agentController = LocalWorkspaceAgentHarness.current
    val noteActions = LocalWorkspaceNoteActions.current
    val dateTimeSettings = LocalDateTimeSettings.current
    val linkSavedMessage = stringResource(Res.string.link_saved)
    val linkReusedMessage = stringResource(Res.string.link_reused)
    val linkUndoLabel = stringResource(Res.string.link_undo)
    val linkUndoFailed = stringResource(Res.string.link_undo_failed)
    val untitledNoteLabel = stringResource(Res.string.editor_sidebar_untitled_note)
    val blockDeletedMessage = stringResource(Res.string.editor_block_deleted_toast)
    val undoActionLabel = stringResource(Res.string.editor_action_undo)
    val noteRestoredMessage = stringResource(Res.string.editor_note_restored_toast)
    val exportUnavailableMessage = stringResource(Res.string.editor_export_unavailable)
    ConfigureEditorContentNames(state)
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(linkController?.undoCreation) {
        if (linkController?.undoCreation == null) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            if (linkController.reused) linkReusedMessage else linkSavedMessage,
            linkUndoLabel,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed && !linkController.undoLastCreation()) {
            snackbarHostState.showSnackbar(linkUndoFailed)
        }
    }
    LaunchedEffect(state.blockDeletedEventVersion) {
        if (state.blockDeletedEventVersion <= 0L) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = blockDeletedMessage,
            actionLabel = undoActionLabel,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            state.undo()
        }
    }

    val searchFocusRequester = remember { FocusRequester() }
    var settingsSelected by rememberSaveable { mutableStateOf(false) }
    var librarySelected by rememberSaveable { mutableStateOf(false) }
    var tagRequest by remember { mutableStateOf<SupertagEditRequest?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var createAfterTag by remember { mutableStateOf(false) }
    var commandPaletteOpen by remember { mutableStateOf(false) }
    var commandPaletteInitialQuery by remember { mutableStateOf("") }
    var shortcutsDialogOpen by remember { mutableStateOf(false) }
    var outlineToggleSignal by remember { mutableLongStateOf(0L) }
    var pendingSchemaImportBundle by remember { mutableStateOf<TagloomSchemaExchangeBundle?>(null) }
    val tagController = remember(state, supertagController) { supertagController ?: WorkspaceSupertagController(null, state) }
    val exchange = remember(state, exchangeController) { exchangeController ?: WorkspaceExchangeController(null, state) }

    val openCommandPalette: (String) -> Unit = { initialQuery ->
        commandPaletteInitialQuery = initialQuery
        commandPaletteOpen = true
    }
    val notifyToast: (String) -> Unit = { message ->
        coroutineScope.launch { snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short) }
    }
    val togglePinNote: (ObjectId) -> Unit = { targetId ->
        val updated = state.togglePinDocument(targetId)
        if (updated != null) {
            coroutineScope.launch {
                noteActions?.saveDocumentById(targetId)
                val title = updated.note.title.trim().ifEmpty { untitledNoteLabel }
                val message = getString(
                    if (updated.note.pinned) Res.string.note_pinned_toast else Res.string.note_unpinned_toast,
                    title,
                )
                snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
            }
        }
    }
    val movePinnedNote: (ObjectId, Int) -> Unit = { targetId, delta ->
        val mutated = state.movePinnedDocument(targetId, delta)
        if (mutated.isNotEmpty()) {
            coroutineScope.launch {
                mutated.forEach { doc -> noteActions?.saveDocumentById(doc.id) }
            }
        }
    }
    val importMarkdownAction: () -> Unit = {
        val gateway = documentFileGateway
        if (gateway == null) {
            notifyToast(exportUnavailableMessage)
        } else {
            coroutineScope.launch {
                val title = getString(Res.string.exchange_md_import)
                val summary = runCatching { exchange.importMarkdownNotes(gateway, title) }
                    .onFailure { notifyToast(getString(Res.string.exchange_operation_failed)) }
                    .getOrNull()
                if (summary != null && summary.importedCount > 0) {
                    agentController?.syncRecentNotes()
                    notifyToast(getString(Res.string.exchange_md_import_done, summary.importedCount))
                }
            }
        }
    }
    val exportMarkdownZipAction: () -> Unit = {
        val gateway = documentFileGateway
        if (gateway == null) {
            notifyToast(exportUnavailableMessage)
        } else {
            coroutineScope.launch {
                val count = runCatching { exchange.exportMarkdownZip(gateway) }
                    .onFailure { notifyToast(getString(Res.string.exchange_operation_failed)) }
                    .getOrNull() ?: 0
                if (count > 0) {
                    notifyToast(getString(Res.string.exchange_md_export_done, count))
                }
            }
        }
    }
    val importSchemaAction: () -> Unit = {
        val gateway = documentFileGateway
        if (gateway == null) {
            notifyToast(exportUnavailableMessage)
        } else {
            coroutineScope.launch {
                val title = getString(Res.string.exchange_schema_import)
                runCatching { exchange.pickSchemaBundle(gateway, title) }
                    .onSuccess { bundle -> if (bundle != null) pendingSchemaImportBundle = bundle }
                    .onFailure { notifyToast(getString(Res.string.exchange_schema_invalid)) }
            }
        }
    }
    val exportAllSchemaAction: () -> Unit = {
        val gateway = documentFileGateway
        if (gateway == null) {
            notifyToast(exportUnavailableMessage)
        } else {
            coroutineScope.launch {
                val ok = runCatching { exchange.exportSchemaJson(gateway, state.tagDefinitions.toList()) }
                    .onFailure { notifyToast(getString(Res.string.exchange_operation_failed)) }
                    .getOrDefault(false)
                if (ok) notifyToast(getString(Res.string.exchange_schema_export_done))
            }
        }
    }
    val exportSingleSchemaAction: (TagDefinition) -> Unit = { targetTag ->
        val gateway = documentFileGateway
        if (gateway == null) {
            notifyToast(exportUnavailableMessage)
        } else {
            coroutineScope.launch {
                val ok = runCatching {
                    exchange.exportSchemaJson(gateway, listOf(targetTag), "tagloom-type-${targetTag.name}")
                }.onFailure { notifyToast(getString(Res.string.exchange_operation_failed)) }
                    .getOrDefault(false)
                if (ok) notifyToast(getString(Res.string.exchange_schema_export_done))
            }
        }
    }
    val importBookmarksAction: () -> Unit = {
        val gateway = documentFileGateway
        if (gateway == null) {
            notifyToast(exportUnavailableMessage)
        } else {
            coroutineScope.launch {
                val title = getString(Res.string.exchange_bookmarks_import)
                val groupName = getString(Res.string.link_group)
                val summary = runCatching { exchange.importBookmarks(gateway, title, groupName) }
                    .onFailure { notifyToast(getString(Res.string.exchange_operation_failed)) }
                    .getOrNull()
                if (summary != null) {
                    agentController?.syncRecentNotes()
                    notifyToast(
                        getString(
                            Res.string.exchange_bookmarks_import_done,
                            summary.createdCount,
                            summary.skippedDuplicateCount,
                        ),
                    )
                }
            }
        }
    }
    val exportBookmarksAction: (Boolean) -> Unit = { asJson ->
        val gateway = documentFileGateway
        if (gateway == null) {
            notifyToast(exportUnavailableMessage)
        } else {
            coroutineScope.launch {
                val count = runCatching { exchange.exportBookmarks(gateway, asJson) }
                    .onFailure { notifyToast(getString(Res.string.exchange_operation_failed)) }
                    .getOrNull() ?: 0
                if (count > 0) {
                    notifyToast(getString(Res.string.exchange_bookmarks_export_done, count))
                } else {
                    notifyToast(getString(Res.string.exchange_bookmarks_empty))
                }
            }
        }
    }

    val dismissSpecialPages = {
        linkController?.collection?.close()
        settingsSelected = false
        librarySelected = false
        tagRequest = null
        createAfterTag = false
    }
    val openTag: (TagDefinition, Boolean) -> Unit = { definition, attach ->
        if (!tagController.busy) {
            tagController.clearError()
            settingsSelected = false
            tagRequest = SupertagEditRequest(definition, attach)
        }
    }
    val createWithTag: (TagDefinition) -> Unit = { definition ->
        pickerOpen = false
        dismissSpecialPages()
        agentController?.fullScreenAgentActive = false
        agentController?.allNotesPageActive = false
        agentController?.memoryCenterPageActive = false
        if (definition.id == LinkNoteSchemas.TYPE_ID && linkController?.available == true) {
            linkController.begin()
        } else {
            val (localDate, isoNow) = resolveCurrentLocalDateAndIso(dateTimeSettings)
            state.createDocumentWithSupertag(
                tagId = definition.id,
                initialLocalDate = localDate,
                initialDateTimeIso = isoNow,
            )
            state.newNoteTitleFocusId = state.selectedDocumentId
            state.selectedDocumentId?.let { agentController?.promoteRecentNote(it) }
        }
    }
    val createWithPreset: (PresetNoteTypeBundle) -> Unit = { bundle ->
        pickerOpen = false
        coroutineScope.launch {
            val enabled = tagController.enablePreset(bundle) ?: return@launch
            createWithTag(enabled)
        }
    }
    val openAgentSettingsAction = {
        dismissSpecialPages()
        onRequestAgentSettings?.invoke()
        if (settingsContent != null) settingsSelected = true
    }

    val exportFailedMessage = stringResource(Res.string.editor_export_failed)
    val defaultDatabaseName = stringResource(Res.string.database_default_name)
    val databaseOperationFailed = stringResource(Res.string.database_operation_failed)
    val exportSuccessMessages = mapOf(
        DocumentExportFormat.MARKDOWN to stringResource(Res.string.editor_export_success, stringResource(Res.string.editor_export_markdown_name)),
        DocumentExportFormat.HTML to stringResource(Res.string.editor_export_success, stringResource(Res.string.editor_export_html_name)),
        DocumentExportFormat.PDF to stringResource(Res.string.editor_export_success, stringResource(Res.string.editor_export_pdf_name)),
        DocumentExportFormat.WORD to stringResource(Res.string.editor_export_success, stringResource(Res.string.editor_export_word_name)),
    )
    val document = state.selectedDocument
    val noteSearch = remember(document?.id) { NoteSearchState(state) }
    LaunchedEffect(
        agentController,
        state.selectedDocumentId,
        document?.note?.title,
        document?.note?.aiAccessPolicy,
        document?.note?.directTagIds,
        agentController?.companionVisible,
        agentController?.fullScreenAgentActive,
        agentController?.allNotesPageActive,
        agentController?.memoryCenterPageActive,
        agentController?.threads,
    ) {
        if (agentController != null && agentController.available && agentController.companionVisible) {
            agentController.syncCompanionThreadForCurrentContext()
        }
    }
    val workspaceFocus = remember { FocusRequester() }
    val closeNoteSearch = { noteSearch.close(); workspaceFocus.requestFocus(); Unit }

    val saveTagDefinition = onSaveTagDefinition ?: { definition: TagDefinition, attach: Boolean ->
        state.upsertTagDefinition(definition)
        if (attach) state.setAppliedObjectType(definition.id)
    }
    val savePropertyDefinition = onSavePropertyDefinition ?: { definition: PropertyDefinition, destination: PropertyDefinitionDestination ->
        state.upsertPropertyDefinition(definition)
        when (destination) {
            PropertyDefinitionDestination.CurrentNote -> state.setPropertyAttached(definition.id, attached = true)
            PropertyDefinitionDestination.Workspace -> Unit
            is PropertyDefinitionDestination.Tag -> state.upsertTagDefinition(state.bindPropertyToTag(destination.tagId, definition.id))
        }
    }
    val createPropertyOption = onCreatePropertyOption ?: { propertyId: PropertyId, label: String ->
        val plan = state.planFreePropertyOption(propertyId, label)
        state.applyFreePropertyOption(plan.definition, plan.optionId)
    }
    val createDocument = { if (!tagController.busy) pickerOpen = true; Unit }
    val navigateBackAction: () -> Unit = {
        if (!tagController.busy && state.canNavigateBack) {
            dismissSpecialPages()
            agentController?.fullScreenAgentActive = false
            agentController?.allNotesPageActive = false
            agentController?.memoryCenterPageActive = false
            state.navigateBack()
        }
    }
    val navigateForwardAction: () -> Unit = {
        if (!tagController.busy && state.canNavigateForward) {
            dismissSpecialPages()
            agentController?.fullScreenAgentActive = false
            agentController?.allNotesPageActive = false
            agentController?.memoryCenterPageActive = false
            state.navigateForward()
        }
    }
    val requestDeleteNote: (EditorDocument) -> Unit = { target ->
        coroutineScope.launch {
            val displayTitle = target.note.title.trim().ifEmpty { untitledNoteLabel }
            val deletedMessage = getString(Res.string.editor_note_deleted_toast, displayTitle)
            if (noteActions != null) {
                val staged = noteActions.stageDeleteNote(target.id) ?: return@launch
                agentController?.syncRecentNotes()
                val result = snackbarHostState.showSnackbar(
                    message = deletedMessage,
                    actionLabel = undoActionLabel,
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    if (noteActions.undoPendingDelete() != null) {
                        agentController?.syncRecentNotes()
                        snackbarHostState.showSnackbar(noteRestoredMessage, duration = SnackbarDuration.Short)
                    }
                } else {
                    noteActions.commitPendingDelete(staged.document.id)
                }
            } else {
                val removedIndex = state.documents.indexOfFirst { it.id == target.id }
                if (removedIndex < 0) return@launch
                state.removeDocument(target.id)
                agentController?.syncRecentNotes()
                val result = snackbarHostState.showSnackbar(
                    message = deletedMessage,
                    actionLabel = undoActionLabel,
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    state.restoreDocument(target, removedIndex)
                    agentController?.syncRecentNotes()
                    snackbarHostState.showSnackbar(noteRestoredMessage, duration = SnackbarDuration.Short)
                }
            }
        }
    }
    val exportDocument: (EditorDocument, DocumentExportFormat) -> Unit = { targetDoc, format ->
        val gateway = documentFileGateway
        if (gateway == null) {
            coroutineScope.launch { snackbarHostState.showSnackbar(exportUnavailableMessage) }
        } else {
            coroutineScope.launch {
                val exported = runCatching {
                    gateway.exportDocument(
                        DocumentExportRequest(
                            suggestedBaseName = targetDoc.note.title.toSafeFileBaseName(),
                            note = targetDoc.note,
                            format = format,
                        ),
                    )
                }.getOrElse {
                    snackbarHostState.showSnackbar(exportFailedMessage)
                    false
                }
                if (exported) snackbarHostState.showSnackbar(requireNotNull(exportSuccessMessages[format]))
            }
        }
    }

    val paletteActions = rememberWorkspacePaletteActions(
        state = state,
        coroutineScope = coroutineScope,
        hasAgentHarness = agentController?.available == true,
        hasCurrentDocument = document != null,
        onCreateDocument = createDocument,
        onCreateThread = agentController?.takeIf { it.available }?.let { ac ->
            {
                dismissSpecialPages()
                coroutineScope.launch { ac.startNewThread(incognito = false, openFullScreen = true) }
            }
        },
        onToggleCompanion = agentController?.takeIf { it.available }?.let { ac ->
            {
                dismissSpecialPages()
                ac.toggleCompanionPane()
            }
        },
        onToggleOutline = document?.let {
            {
                dismissSpecialPages()
                agentController?.fullScreenAgentActive = false
                agentController?.allNotesPageActive = false
                agentController?.memoryCenterPageActive = false
                outlineToggleSignal += 1L
            }
        },
        onOpenAllNotes = agentController?.let { ac ->
            { dismissSpecialPages(); ac.openAllNotesPage() }
        },
        onOpenMemoryCenter = agentController?.let { ac ->
            { dismissSpecialPages(); ac.openMemoryCenterPage() }
        },
        onOpenLinks = linkController?.takeIf { it.available }?.let { lc ->
            { dismissSpecialPages(); lc.collection.showAll() }
        },
        onOpenSupertags = {
            if (!tagController.busy) {
                dismissSpecialPages()
                librarySelected = true
                tagController.clearError()
            }
        },
        onOpenSettings = settingsContent?.let {
            { if (!tagController.busy) { dismissSpecialPages(); settingsSelected = true } }
        },
        onOpenShortcuts = { shortcutsDialogOpen = true },
        onExportMarkdown = document?.takeIf { documentFileGateway != null }?.let { targetDoc ->
            { exportDocument(targetDoc, DocumentExportFormat.MARKDOWN) }
        },
        onTogglePinCurrentNote = document?.let { targetDoc -> { togglePinNote(targetDoc.id) } },
        onImportMarkdown = if (documentFileGateway != null) importMarkdownAction else null,
        onExportAllMarkdownZip = if (documentFileGateway != null) exportMarkdownZipAction else null,
        onLockWorkspace = onLockWorkspace,
    )

    CompositionLocalProvider(LocalSupertagEditor provides openTag) {
        Box(modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val showDesktopShortcutSearch = maxWidth >= 720.dp
                val inOverlaySubpage = librarySelected || tagRequest != null || linkController?.collection?.visible == true
                val isEditingNoteView = document != null && !settingsSelected && !inOverlaySubpage &&
                    agentController?.fullScreenAgentActive != true &&
                    agentController?.allNotesPageActive != true &&
                    agentController?.memoryCenterPageActive != true

                val shortcutActions = WorkspaceGlobalShortcutActions(
                    isEditingNoteView = isEditingNoteView,
                    canUndo = state.canUndo,
                    canRedo = state.canRedo,
                    hasAgentHarness = agentController?.available == true,
                    onCreateDocument = createDocument,
                    onOpenCommandPalette = openCommandPalette,
                    onToggleShortcutsHelp = { shortcutsDialogOpen = !shortcutsDialogOpen },
                    onToggleCompanion = {
                        dismissSpecialPages()
                        agentController?.toggleCompanionPane()
                    },
                    onUndo = { state.undo() },
                    onRedo = { state.redo() },
                    onNavigateBack = navigateBackAction,
                    onNavigateForward = navigateForwardAction,
                )

                val navigationModifier = Modifier
                    .fillMaxSize()
                    .focusRequester(workspaceFocus)
                    .focusable()
                    .onWorkspaceMouseNavigation(
                        onNavigateBack = navigateBackAction,
                        onNavigateForward = navigateForwardAction,
                    )
                    .onPreviewKeyEvent { event ->
                        if (handleNoteSearchKeyEvent(event, noteSearch, isEditingNoteView, closeNoteSearch)) {
                            return@onPreviewKeyEvent true
                        }
                        handleWorkspaceGlobalKeyEvent(event, shortcutActions)
                    }

                WorkspaceDualFormStage(
                    maxWidth = maxWidth,
                    state = state,
                    navigationModifier = navigationModifier,
                    inOverlaySubpage = inOverlaySubpage,
                    onCreateDocument = createDocument,
                    onOpenLinks = if (linkController?.available == true) ({
                        dismissSpecialPages()
                        linkController.collection.showAll()
                    }) else null,
                    onOpenSupertags = {
                        if (!tagController.busy) {
                            dismissSpecialPages()
                            librarySelected = true
                            tagController.clearError()
                        }
                    },
                    onOpenSettings = settingsContent?.let {
                        { if (!tagController.busy) { dismissSpecialPages(); settingsSelected = true } }
                    },
                    onOpenAgentSettings = openAgentSettingsAction,
                    onSaveRequest = onSaveRequest,
                    sidebarContent = { sidebarModifier, onCloseDrawer ->
                        WorkspaceSidebar(
                            state = state,
                            searchFocusRequester = searchFocusRequester,
                            onCreateDocument = { onCloseDrawer(); createDocument() },
                            onSelectDocument = { documentId ->
                                onCloseDrawer()
                                if (!tagController.busy) {
                                    dismissSpecialPages()
                                    if (agentController != null) agentController.selectNoteFromSidebarRecent(documentId)
                                    else state.selectDocument(documentId)
                                }
                            },
                            onOpenSettings = settingsContent?.let {
                                { onCloseDrawer(); if (!tagController.busy) { dismissSpecialPages(); settingsSelected = true } }
                            },
                            settingsSelected = settingsSelected,
                            onOpenSupertags = {
                                onCloseDrawer()
                                if (!tagController.busy) {
                                    dismissSpecialPages(); librarySelected = true; tagController.clearError()
                                }
                            },
                            supertagsSelected = librarySelected || tagRequest != null,
                            modifier = sidebarModifier,
                            storageMode = storageMode,
                            onOpenLinks = if (linkController?.available == true) ({
                                onCloseDrawer(); dismissSpecialPages(); linkController.collection.showAll()
                            }) else null,
                            linksSelected = linkController?.collection?.visible == true,
                            onOpenAllNotes = agentController?.let { ac ->
                                { onCloseDrawer(); dismissSpecialPages(); ac.openAllNotesPage() }
                            },
                            allNotesSelected = !inOverlaySubpage && agentController?.allNotesPageActive == true && agentController.fullScreenAgentActive != true,
                            onOpenMemoryCenter = agentController?.let { ac ->
                                { onCloseDrawer(); dismissSpecialPages(); ac.openMemoryCenterPage() }
                            },
                            memoryCenterSelected = !inOverlaySubpage && agentController?.memoryCenterPageActive == true && agentController.fullScreenAgentActive != true,
                            onDismissSpecialPages = { onCloseDrawer(); dismissSpecialPages() },
                            onOpenCommandPalette = {
                                onCloseDrawer()
                                openCommandPalette("")
                            },
                            onDeleteDocument = requestDeleteNote,
                            onTogglePinDocument = togglePinNote,
                            onMovePinnedDocument = movePinnedNote,
                            onNotify = notifyToast,
                        )
                    },
                ) { isCompact, showNavButton, onToggleNav ->
                    val editing = tagRequest
                    when {
                        linkController?.collection?.visible == true -> {
                            LinkCollectionPane(
                                state = state,
                                controller = linkController,
                                onImportBookmarks = if (documentFileGateway != null) importBookmarksAction else null,
                                onExportBookmarksHtml = if (documentFileGateway != null) ({ exportBookmarksAction(false) }) else null,
                                onExportBookmarksJson = if (documentFileGateway != null) ({ exportBookmarksAction(true) }) else null,
                            ) { id ->
                                linkController.collection.close()
                                state.selectDocument(id)
                                agentController?.promoteRecentNote(id)
                            }
                        }
                        editing != null -> {
                            SupertagEditorScreen(
                                state, editing, tagController,
                                onBack = { tagRequest = null; createAfterTag = false },
                                onSave = { definition, properties ->
                                    coroutineScope.launch {
                                        if (tagController.save(definition, properties, editing.attachToSelected)) {
                                            tagRequest = null
                                            if (createAfterTag) {
                                                createAfterTag = false; createWithTag(definition)
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        librarySelected -> {
                            SupertagLibraryScreen(
                                state, tagController,
                                onCreate = { openTag(state.createTagDefinitionDraft(""), false) },
                                onEdit = { openTag(it, false) },
                                onBack = { librarySelected = false },
                                onCreateNoteWithTag = createWithTag,
                                onPresetEnabled = { enabledName ->
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            getString(Res.string.supertag_preset_enabled_toast, enabledName),
                                            duration = SnackbarDuration.Short,
                                        )
                                    }
                                },
                                onImportSchema = if (documentFileGateway != null) importSchemaAction else null,
                                onExportAllSchema = if (documentFileGateway != null) exportAllSchemaAction else null,
                                onExportSingleSchema = if (documentFileGateway != null) exportSingleSchemaAction else null,
                            )
                        }
                        agentController?.fullScreenAgentActive == true -> {
                            AgentWorkspaceScreen(
                                controller = agentController,
                                editorState = state,
                                savedQueries = agentController.savedQueriesSnapshot,
                                enabledModels = agentController.enabledModels,
                                isCompactViewport = isCompact,
                                isWideViewport = maxWidth >= 1120.dp,
                                showMenuButton = showNavButton,
                                onOpenMenu = onToggleNav,
                                onOpenSettings = openAgentSettingsAction,
                                onSaveEditorChanges = onSaveRequest,
                            )
                        }
                        agentController?.allNotesPageActive == true -> {
                            AllNotesDatabaseScreen(
                                state = state,
                                onOpenNote = { noteId ->
                                    agentController.allNotesPageActive = false
                                    state.selectDocument(noteId)
                                    agentController.promoteRecentNote(noteId)
                                },
                                onCreateNote = createDocument,
                                onToggleCompanion = if (agentController.available) agentController::toggleCompanionPane else null,
                                companionActive = agentController.companionVisible,
                                onTogglePin = togglePinNote,
                                onImportMarkdown = if (documentFileGateway != null) importMarkdownAction else null,
                                onExportMarkdownZip = if (documentFileGateway != null) exportMarkdownZipAction else null,
                            )
                        }
                        agentController?.memoryCenterPageActive == true -> {
                            MemoryCenterDatabaseScreen(
                                state = state,
                                onOpenNote = { noteId ->
                                    agentController.memoryCenterPageActive = false
                                    state.selectDocument(noteId)
                                },
                                onOrganizeWithAgent = if (agentController.available) { prompt ->
                                    coroutineScope.launch {
                                        agentController.memoryCenterPageActive = false
                                        agentController.startNewThread(incognito = false, openFullScreen = true)
                                        agentController.promptDraft = prompt
                                        agentController.sendMessage()
                                    }
                                } else null,
                                onToggleCompanion = if (agentController.available) agentController::toggleCompanionPane else null,
                                companionActive = agentController.companionVisible,
                            )
                        }
                        document == null && agentController?.activeReviewProposal != null -> {
                            androidx.compose.material3.Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.surface,
                            ) {
                                AgentSharedDiffDocumentView(
                                    controller = agentController,
                                    proposal = agentController.activeReviewProposal!!,
                                    targetDocument = null,
                                )
                            }
                        }
                        document == null -> {
                            EmptyWorkspace(onCreate = createDocument, modifier = Modifier.fillMaxSize())
                        }
                        else -> {
                            EditorPane(
                                state = state,
                                document = document,
                                search = noteSearch,
                                onCloseSearch = closeNoteSearch,
                                databaseController = databaseController,
                                onCreateDatabaseBlock = createDatabase@{ blockId ->
                                    val documentId = state.selectedDocumentId ?: return@createDatabase
                                    val controller = databaseController ?: return@createDatabase
                                    coroutineScope.launch {
                                        controller.createDatabaseBlock(
                                            documentId = documentId,
                                            blockId = blockId,
                                            name = defaultDatabaseName,
                                            sourceTypeId = WorkspaceDefaults.DEFAULT_NOTE_TAG_ID,
                                        )
                                        if (controller.operationFailed) snackbarHostState.showSnackbar(databaseOperationFailed)
                                    }
                                },
                                onExport = { format -> exportDocument(document, format) },
                                onSaveRequest = onSaveRequest,
                                onWorkspaceMenuRequest = onWorkspaceMenuRequest,
                                onSaveTagDefinition = saveTagDefinition,
                                onSavePropertyDefinition = savePropertyDefinition,
                                onCreatePropertyOption = createPropertyOption,
                                saving = saving,
                                modifier = Modifier.fillMaxSize(),
                                searchMenu = searchMenu,
                                workspaceMenu = workspaceMenu,
                                outlineToggleSignal = outlineToggleSignal,
                                onNavigateBack = navigateBackAction,
                                onNavigateForward = navigateForwardAction,
                                onOpenShortcuts = { shortcutsDialogOpen = true },
                                onTogglePin = { togglePinNote(document.id) },
                            )
                        }
                    }
                }

                if (pickerOpen) {
                    SupertagNotePicker(
                        state, !showDesktopShortcutSearch,
                        onSelect = createWithTag,
                        onCreate = { name ->
                            pickerOpen = false; createAfterTag = true
                            openTag(state.createTagDefinitionDraft(name), false)
                        },
                        onManage = {
                            pickerOpen = false; dismissSpecialPages(); librarySelected = true
                        },
                        onDismiss = { pickerOpen = false },
                        onSelectPreset = createWithPreset,
                    )
                }
                if (linkController != null) StandaloneLinkEntry(state, linkController)
            }
            if (commandPaletteOpen) {
                CommandPaletteDialog(
                    state = state,
                    initialQuery = commandPaletteInitialQuery,
                    actions = paletteActions,
                    onSelectNote = { noteId ->
                        commandPaletteOpen = false
                        if (!tagController.busy) {
                            dismissSpecialPages()
                            if (agentController != null) {
                                agentController.selectNoteFromSidebarRecent(noteId)
                                agentController.promoteRecentNote(noteId)
                            } else {
                                state.selectDocument(noteId)
                            }
                        }
                    },
                    onDismiss = { commandPaletteOpen = false },
                )
            }
            if (shortcutsDialogOpen) {
                ShortcutCheatSheetDialog(
                    onDismiss = { shortcutsDialogOpen = false },
                )
            }
            pendingSchemaImportBundle?.let { bundle ->
                SchemaImportPreviewDialog(
                    bundle = bundle,
                    busy = exchange.busy,
                    onConfirm = { strategy ->
                        coroutineScope.launch {
                            runCatching { exchange.commitSchemaImport(bundle, strategy) }
                                .onSuccess { plan ->
                                    pendingSchemaImportBundle = null
                                    notifyToast(
                                        getString(
                                            Res.string.exchange_schema_import_done,
                                            plan.tagsToSave.size,
                                            plan.propertiesToSave.size,
                                        ),
                                    )
                                }
                                .onFailure {
                                    notifyToast(getString(Res.string.exchange_operation_failed))
                                }
                        }
                    },
                    onDismiss = { pendingSchemaImportBundle = null },
                )
            }
            if (settingsSelected && settingsContent != null) {
                settingsContent { settingsSelected = false }
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
            )
        }
    }
}

/** 渲染尚无选中文档时的直接创建入口。 */
@Composable
private fun EmptyWorkspace(onCreate: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(Res.string.editor_empty_title), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(Res.string.editor_empty_description),
                modifier = Modifier.padding(top = 8.dp, bottom = 18.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TagloomPrimaryButton(text = stringResource(Res.string.editor_action_new_note), onClick = onCreate)
        }
    }
}

/** 把笔记标题收敛为不含路径语义的建议文件基础名。 */
private fun String.toSafeFileBaseName(): String = trim()
    .map { character -> if (character.isLetterOrDigit() || character in "-_ ") character else '_' }
    .joinToString(separator = "")
    .trim()
    .ifBlank { "tagloom-note" }
    .take(80)
