package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ReasonClass
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.Txt
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The Certificates that are not Ready, expired, or close to their end and not renewed. */
object CertManagerModule : IntegrationModule<List<JsonObject>> {
  private const val CERTIFICATE = "Certificate"
  private const val PLURAL = "certificates"

  override val kind = IntegrationKind.CERT_MANAGER

  override val lists = setOf(Listed(IntegrationPages.CERT_MANAGER, PLURAL))

  override val watched = mapOf(IntegrationPages.CERT_MANAGER to setOf(CERTIFICATE))

  override val reasonClass = ReasonClass.CERTIFICATE

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): List<JsonObject> = IntegrationReads.listed(kube, versionOf, IntegrationPages.CERT_MANAGER, CERTIFICATE, PLURAL)

  /** Failing first. */
  override fun problems(read: List<JsonObject>, now: Instant): List<AttentionItem.OfModule> =
    Attention.troubled(read) { IntegrationPages.certificateTrouble(it, now) }.map { (namespace, name, t) -> item(namespace, name, t.message, t.failing) }

  internal fun item(namespace: String, name: String, message: Txt, failing: Boolean) =
    AttentionItem.OfModule(kind, CERTIFICATE, IntegrationPages.CERT_MANAGER, namespace, name, message, failing, if (failing) Reason.FAILING else Reason.EXPIRING)

  override fun endsAhead(read: List<JsonObject>, now: Instant): List<ComingUp.Certificate> = QuietNow.certificates(read, now)

  override fun groupTitle(trouble: String): Int = if (trouble == Reason.FAILING) R.string.now_group_certificates_failing else R.string.now_group_certificates_expiring
}
