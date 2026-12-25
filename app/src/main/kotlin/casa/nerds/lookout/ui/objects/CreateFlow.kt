package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.Drafted
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.Box
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.reason
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.kube.InlineCredentials
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.CreateForm
import casa.nerds.lookout.kube.CreateProblem
import casa.nerds.lookout.kube.CreateRead
import casa.nerds.lookout.kube.FormNames
import casa.nerds.lookout.kube.Named
import casa.nerds.lookout.kube.NewObject
import casa.nerds.lookout.kube.Offer
import casa.nerds.lookout.kube.PortOf
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.SchemaSkeleton
import casa.nerds.lookout.kube.YamlCreate
import casa.nerds.lookout.kube.YamlEdit
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.store.DraftId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * Where a creation starts: [namespace], the one the screen is in, for documents that name none;
 * [kind] (with its [group]) for a skeleton of that kind, or [from], an object to copy. With
 * neither, the kind is asked first ([CreateKinds]), those [near] named before the others, in any
 * word the cluster knows them by. [again] is for an object that is gone,
 * made under its own name. [said] stands over its text and [folded] is one tap under it. [id] keeps
 * the text apart from the other creations of the cluster while it is written.
 */
data class CreateStart(val id: String, val namespace: String?, val kind: String? = null, val group: String? = null, val from: JsonObject? = null, val near: List<String> = emptyList(), val again: Boolean = false, val said: List<Txt> = emptyList(), val folded: List<Txt> = emptyList()) {
  companion object {
    /** Keeps a start that copies no object across a screen built again (a configuration change), as an edit's text is kept. */
    val Saver: Saver<CreateStart?, Any> =
      listSaver(save = { s -> s?.let { listOf(it.id, it.namespace, it.kind, it.group, it.near.joinToString(",")) }.orEmpty() }, restore = { l -> l.firstOrNull()?.let { CreateStart(it, l[1], l[2], l[3], near = l[4].orEmpty().split(',').filter { w -> w.isNotEmpty() }) } })
  }
}

/** Creates from [start], once the kind of the new object is picked when [start] names none, or one the cluster does not serve, and no text was left there before. */
@Composable
fun CreateFlow(start: CreateStart, navigate: (NavKey) -> Unit, onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  var picked by rememberSaveable(start.id, stateSaver = CreateStart.Saver) {
    val left = YamlDrafts.has(DraftId(app.clusters.selected.value?.key.orEmpty(), "create ${start.id}"))
    mutableStateOf(start.takeIf { it.kind != null || it.from != null || left })
  }
  var unknown by rememberSaveable(start.id) { mutableStateOf(false) }
  // A copy is not saved, and a start that names its kind needs no picking.
  val ready = if (!unknown && (start.kind != null || start.from != null)) start else picked
  val ask = {
    picked = null
    unknown = true
  }
  if (ready != null) CreateObjects(ready, navigate, ask, onDone)
  else CreateKindSheet(start.near, start.kind.orEmpty(), onPick = { picked = start.of(it) }, onYaml = { picked = start.copy(kind = null, group = null) }, onDismiss = onDone)
}

/** This start for a new object of [type]; its text is kept apart from those of the other kinds. */
private fun CreateStart.of(type: ResourceType) = copy(id = "$id ${type.kind}.${type.group}", kind = type.kind, group = type.group)

/**
 * Creating objects on the cluster in use: the form of a new object of one kind ([CreateForm]),
 * or the YAML editor for the rest and once the person asks for it, over the screen, then
 * [ConfirmCreate] on top of it. Each document goes to the collection of its kind; a namespaced
 * one without a namespace goes to the one [start] names, else `default`. Leaving the
 * confirmation before anything was sent comes back to the form or the text, and leaving it when not all was
 * created keeps the text for the next time; [navigate] opens an object
 * that was created; [onDone] closes it all.
 */
@Composable
private fun CreateObjects(start: CreateStart, navigate: (NavKey) -> Unit, onUnknown: () -> Unit, onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  // The cluster in use when the flow opened: the text, the dry runs and the requests all go to it.
  val stored = remember { app.clusters.selected.value }
  val data by produceState<ClusterData?>(null) { value = stored?.let { app.clusters.awaitLoaded(); app.data(it) } }
  val named = stored?.let(app.clusters::nameOf).orEmpty()
  val d = data ?: return
  val catalog by d.catalog.state.collectAsStateWithLifecycle()
  // Built-in kinds need no catalog: a cluster whose discovery fails can still create them.
  val known = catalog.value != null || catalog.error != null
  val namespace = start.namespace ?: DEFAULT_NAMESPACE
  val id = DraftId(stored?.key.orEmpty(), "create ${start.id}")
  if (!known) {
    YamlEditorWindow(remember { YamlDraft(JsonObject(emptyMap()), "") }, stringResource(R.string.create_yaml), "$namespace · $named", null, stringResource(R.string.create_reading), canReview = false, onClose = onDone, onReview = { null }) {}
    return
  }
  val type = remember(catalog.value) { start.kind?.let { typeOf(it, start.group, catalog.value) } }
  if (start.kind != null && type == null && catalog.value != null && !YamlDrafts.has(id)) {
    LaunchedEffect(Unit) { onUnknown() }
    return
  }
  // A new object of a kind starts from its schema, read once, unless its text was started already.
  val schema by
    produceState(if (start.from == null && type != null && !YamlDrafts.has(id)) SkeletonRead.Reading else SkeletonRead.Skipped, type) {
      if (value != SkeletonRead.Reading || type == null) return@produceState
      value =
        try {
          d.skeleton(type)?.let(SkeletonRead::Ready) ?: SkeletonRead.Failed
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          SkeletonRead.Failed
        }
    }
  if (schema == SkeletonRead.Reading) {
    YamlEditorWindow(remember { YamlDraft(JsonObject(emptyMap()), "") }, stringResource(R.string.create_yaml), "$namespace · $named", null, stringResource(R.string.create_reading_schema, type?.kind.orEmpty()), canReview = false, onClose = onDone, onReview = { null }) {}
    return
  }
  val resources = LocalContext.current.resources
  // The credentials a copy leaves out ([YamlCreate.duplicate]), for the person to set.
  val unset = remember(start.from) { start.from?.takeUnless { start.again }?.let(InlineCredentials::unset).orEmpty() }
  val body = (schema as? SkeletonRead.Ready)?.fields
  val fields = remember(type, body) { if (type != null && body != null) CreateForm.of(type, body, asksNamespace = start.namespace == null) else null }
  // Once the YAML is open it stays: a text edited by hand does not go back into the fields.
  var asYaml by rememberSaveable { mutableStateOf(false) }
  if (type != null && body != null && fields != null && !asYaml && !YamlDrafts.has(id)) {
    // A credential being typed is not written to disk with the state of the screen.
    val form = if (CreateForm.secret(type)) remember { CreateFormState() } else rememberSaveable(saver = CreateFormState.Saver) { CreateFormState() }
    var made by remember { mutableStateOf<List<NewObject>?>(null) }
    val skeleton = { SchemaSkeleton.text(type, start.namespace, body) { it.resolve(resources) } }
    val written = { CreateForm.text(type, start.namespace, body, fields + form.added, form.typed) { it.resolve(resources) } }
    // The text opens as typed in the form, over an empty skeleton: closing it asks first, and its hints are those left.
    val toYaml = {
      val opened = skeleton()
      val _ = YamlDrafts.start(id) { YamlDraft(JsonObject(emptyMap()), opened.text, YamlGhosts(opened.hints), typed = written().text) }
      asYaml = true
    }
    CreateFormWindow(
      type,
      listOfNotNull(start.namespace.takeIf { type.namespaced }, named).joinToString(" · "),
      fields,
      form,
      onYaml = toYaml,
      onReview = {
        when (val r = YamlCreate.read(written().text, catalog.value, namespace)) {
          is CreateRead.Ok -> made = r.objects
          // The form cannot say what is wrong with a text: the editor points at it.
          is CreateRead.Bad -> toYaml()
        }
      },
      onClose = onDone,
      body = body,
      schema = rememberKindSchema(ExplainKey(type.kind, type.group.takeIf { it.isNotEmpty() }, type.version)),
      offers = { f ->
        val into = start.namespace ?: form[CreateForm.NAMESPACE].trim().ifEmpty { DEFAULT_NAMESPACE }
        val port = FormNames.port(type, f, form::text)
        if (f == CreateForm.NAMESPACE) namespacesOf(d) else if (port != null) portsOf(d, port, into) else namesOf(d, catalog.value, FormNames.of(type, f), into) + wordsOf(catalog.value, type, f)
      },
    )
    made?.let { list ->
      ConfirmCreate(list, d::write, d::confirmed, stored, onBack = { made = null }, onOpen = { key, _ ->
        onDone()
        navigate(key)
      }, onDone = { all ->
        // What did not go through is kept as text, for the next Create from here.
        if (!all) toYaml()
        onDone()
      })
    }
    return
  }
  val draft =
    remember(id) {
      YamlDrafts.start(id) {
        val copy = start.from?.let { YamlCreate.duplicate(it, start.again) }
        val skeleton = if (copy == null && type != null && body != null) SchemaSkeleton.text(type, start.namespace, body) { it.resolve(resources) } else null
        YamlDraft(copy?.takeIf { start.again } ?: JsonObject(emptyMap()), copy?.let(YamlEdit::write) ?: skeleton?.text ?: YamlCreate.skeleton(type, start.namespace), skeleton?.let { YamlGhosts(it.hints) })
      }
    }
  KeepTyped(id, draft)
  var read by remember { mutableStateOf<Pair<String, CreateRead>?>(null) }
  var review by remember { mutableStateOf<List<NewObject>?>(null) }
  var asked by remember { mutableStateOf(false) }
  val text = draft.value.text
  LaunchedEffect(text, catalog.value) {
    // Typing in a row is read once it pauses.
    delay(READ_AFTER_MS)
    read = text to withContext(Dispatchers.Default) { YamlCreate.read(text, catalog.value, namespace, draft.base) }
  }
  val current = read?.takeIf { it.first == text }?.second
  val objects = (current as? CreateRead.Ok)?.objects?.takeIf { it.isNotEmpty() }
  val empty = remember(text) { draft.ghosts?.of(text)?.firstOrNull() }
  val shown = CreateShown.of(current, empty, asked)
  val problem = shown.problem?.let { b -> b.line to said(b) } ?: shown.empty?.let { g -> g.line to stringResource(R.string.create_bad_empty, g.line, g.field) }
  val close = {
    YamlDrafts.drop(id)
    onDone()
  }
  // A creation that stopped on the way leaves its text for the next Create from here: closing the sheet is how one looks at the cluster.
  val leave = { all: Boolean -> if (all) close() else onDone() }
  YamlEditorWindow(
    draft,
    stringResource(R.string.create_yaml),
    "$namespace · $named",
    problem,
    hint =
      when {
        shown.hintLine != null -> stringResource(R.string.create_empty_hint, shown.hintLine)
        text.isBlank() -> stringResource(R.string.create_hint, namespace)
        else -> null
      },
    canReview = shown.canReview,
    onClose = close,
    onReview = {
      asked = true
      shown.stop ?: run {
        review = objects
        null
      }
    },
  ) {
    if (schema == SkeletonRead.Failed) {
      Text(
        stringResource(R.string.create_schema_unread, type?.kind.orEmpty()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 8.dp),
      )
    }
    if (start.said.isNotEmpty()) {
      Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        start.said.forEach { Text(it.text(), style = MaterialTheme.typography.bodySmall) }
        Details(start.folded.map { it.text() })
      }
    }
    if (unset.isNotEmpty()) {
      Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.create_copy_unset), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(unset.joinToString(", ") { InlineCredentials.text(it) }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
  review?.let { list ->
    ConfirmCreate(list, d::write, d::confirmed, stored, onBack = { review = null }, onOpen = { key, all ->
      leave(all)
      navigate(key)
    }, onDone = leave)
  }
}

/** The namespaces of the cluster by name, as the index of Search knows them; with credentials that may not list them, those of the objects it holds. */
@Composable
internal fun namespacesOf(data: ClusterData): List<Offer> {
  val index by data.metadata.state.collectAsStateWithLifecycle()
  return remember(index.value) { index.value?.objects.orEmpty().mapNotNull { if (it.kind == "Namespace") it.name else it.namespace }.distinct().sorted().map { Offer(it) } }
}

/**
 * The objects of the kinds [named] a new object in [namespace] may name: from the index of Search,
 * or read by name while a field asks for them. Empty while they are read, when they cannot be and
 * for a kind the cluster does not serve: the name is typed.
 */
@Composable
internal fun namesOf(data: ClusterData, catalog: ApiCatalog?, named: List<Named>, namespace: String): List<Offer> =
  named.flatMap { n ->
    key(n.group, n.kind) {
      val listed = remember(data, catalog) { if (n.kind in ResourceTypes.indexed) null else catalog?.find(n.kind, n.group)?.let(data::objectsOf) }
      val found =
        if (listed != null) listed.collectOnPage().value.value
        else {
          val index by data.metadata.state.collectAsStateWithLifecycle()
          remember(index.value) { index.value?.objects?.filter { it.kind == n.kind && it.group == null } }
        }
      remember(found, namespace) { FormNames.offers(n, found.orEmpty(), namespace) }
    }
  }

/** The words the list [field] of a [type] may hold; those that are kinds of the cluster are there once its [catalog] is read. */
@Composable
internal fun wordsOf(catalog: ApiCatalog?, type: ResourceType, field: CreateForm.Field): List<Offer> = remember(catalog, type, field.id) { FormNames.words(type, field, catalog?.kinds.orEmpty()) }

/** The ports of the Service [port] names, for an object in [namespace]; none until its name is one the index of Search knows. */
@Composable
internal fun portsOf(data: ClusterData, port: PortOf, namespace: String): List<Offer> {
  val index by data.metadata.state.collectAsStateWithLifecycle()
  val at = port.namespace ?: namespace
  val known = remember(index.value, port.service, at) { index.value?.objects.orEmpty().any { it.kind == "Service" && it.group == null && it.name == port.service && it.namespace == at } }
  if (!known) return emptyList()
  val ports = remember(data, port.service, at) { data.servicePorts(at, port.service) }.collectOnPage().value.value
  return remember(ports, port.byName) { FormNames.ports(ports.orEmpty(), port.byName) }
}

@Composable
private fun said(b: CreateRead.Bad): String =
  when (val p = b.problem) {
    is CreateProblem.Yaml -> yamlProblemText(p.problem, b.line)
    is CreateProblem.Missing -> stringResource(R.string.create_bad_missing, b.line ?: 1, p.field)
    is CreateProblem.UnknownKind -> stringResource(R.string.create_bad_kind, b.line ?: 1, p.kind, p.apiVersion)
    is CreateProblem.NotText -> stringResource(R.string.create_bad_not_text, b.line ?: 1, p.field)
    is CreateProblem.Twice -> stringResource(R.string.create_bad_twice, b.line ?: 1, p.document)
  }

/**
 * What the editor of a creation shows for [read], the text as last read, and [empty], the first
 * value of a skeleton still left empty (its hint drawn in gray): the problem in red, the line a
 * gray hint names, whether Review is on, and the line Review puts the cursor on instead of going
 * on. An empty value is a hint until Review is tapped ([asked]), then a problem; Review stays on
 * for it and only moves the cursor, so nothing with a value left empty reaches the dry run. A
 * text that is not YAML says so first.
 */
internal data class CreateShown(val problem: CreateRead.Bad?, val empty: YamlGhosts.Ghost?, val hintLine: Int?, val canReview: Boolean, val stop: Int?) {
  companion object {
    fun of(read: CreateRead?, empty: YamlGhosts.Ghost?, asked: Boolean): CreateShown =
      when {
        read is CreateRead.Bad && read.problem is CreateProblem.Yaml -> CreateShown(read, null, null, false, null)
        empty != null -> CreateShown(null, empty.takeIf { asked }, empty.line.takeIf { !asked }, true, empty.line)
        read is CreateRead.Bad -> CreateShown(read, null, null, false, null)
        else -> CreateShown(null, null, null, (read as? CreateRead.Ok)?.objects?.isNotEmpty() == true, null)
      }
  }
}

/** The schema a new object of a kind starts from: not wanted (a copy, an empty text, a text already started), being read, read, or not readable. */
private sealed interface SkeletonRead {
  data object Skipped : SkeletonRead

  data object Reading : SkeletonRead

  data class Ready(val fields: SchemaSkeleton.Node.Fields) : SkeletonRead

  data object Failed : SkeletonRead
}

/**
 * What the page of [key] offers to create: in a Namespace, new objects there; on any other
 * object, read as [obj], a copy of it. Not a copy of a Secret, whose values the text would show.
 */
fun createStart(key: ObjectKey, obj: JsonObject?): CreateStart? =
  when {
    key.kind == "Namespace" && key.group.isNullOrEmpty() -> CreateStart("in ${key.name}", key.name)
    obj != null && !ObjectEdits.secret(obj) -> CreateStart("copy $key", key.namespace, from = obj)
    else -> null
  }

/**
 * What the page of [key], whose object is gone, offers to create: that object again, as last read
 * in [obj]. Not a Secret, and not an object a controller made, which only that controller makes again.
 */
fun createAgain(key: ObjectKey, obj: JsonObject?): CreateStart? =
  obj?.takeIf { !ObjectEdits.secret(it) && ObjectFacts.controller(it) == null }?.let { CreateStart("again $key", key.namespace, from = it, again = true) }

/** What the page of [key] offers to make from its object: [next], to read and complete before it is created. */
fun createNext(key: ObjectKey, next: Drafted): CreateStart = CreateStart("from $key", key.namespace, from = next.obj, again = true, said = next.said, folded = next.folded)

/** The kind a word names (`Deployment`, `deploy`, `certificates.cert-manager.io`), in [group] when given: Lookout's own first, then the cluster's. */
private fun typeOf(word: String, group: String?, catalog: ApiCatalog?): ResourceType? =
  ResourceTypes.forKind(word)?.takeIf { group == null || it.group == group } ?: catalog?.find(word, group)?.type ?: catalog?.resolve(word, group)?.type

/** Where a namespaced object goes when neither its document nor the screen names a namespace, as kubectl does without one in its context. */
private const val DEFAULT_NAMESPACE = "default"

private const val READ_AFTER_MS = 250L
