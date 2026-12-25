package casa.nerds.lookout.cloud.aws

import casa.nerds.lookout.store.PastedConfig
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The AWS CLI's shared files (`src/test/resources/aws/`, made-up values only) and the way each
 * profile signs in from the phone.
 */
class AwsConfigTest {
  private fun fixture(name: String) = javaClass.getResource("/aws/$name")!!.readText()

  private val config = AwsConfig.parse(fixture("config")).config
  private val both = AwsConfig.parse(fixture("config") + AwsConfig.CREDENTIALS_MARK + "\n" + fixture("credentials")).config

  private val keysKey = AwsKeys("AKIAI44QH8DHBEXAMPLE", "je7MtGbClwBF/2Zp9Utk/h3yCo8nvbEXAMPLEKEY", "IQoJb3JpZ2luX2VjEXAMPLE")

  private fun why(way: AwsWay?) = (way as AwsWay.Unusable).why.en()

  @Test
  fun readsTheProfilesOfTheConfigFile() {
    assertEquals(
      listOf("default", "dev", "legacy", "prod-admin", "ci", "keys", "vault", "ec2", "mfa", "chain", "lost", "login-only", "spaced"),
      config.names,
    )
    assertEquals(setOf("example"), config.ssoSessions.keys)
    assertTrue(config.hasConfig)
    assertFalse(config.hasCredentials)
    // Settings Lookout does not use are left out.
    assertEquals(mapOf("region" to "eu-west-3"), config.profiles["default"])
    assertEquals(mapOf("sso_start_url" to "https://example.awsapps.com/start", "sso_region" to "eu-west-1"), config.ssoSessions["example"])
  }

  @Test
  fun readsTheDialectOfTheAwsCli() {
    // `[profile   spaced   ]`, a key in capitals with `:`, a comment after the value, and the
    // nested settings of `s3 =`, whose `region` is not the profile's.
    assertEquals(mapOf("region" to "ap-southeast-2"), config.profiles["spaced"])
    // A `#` that does not follow a space is part of the value.
    assertEquals("https://example.awsapps.com/start#/", config.profiles["legacy"]!!["sso_start_url"])
    // Windows line ends and a byte order mark.
    val windows = AwsConfig.parse("﻿[profile w]\r\nregion = sa-east-1\r\n").config
    assertEquals(mapOf("w" to mapOf("region" to "sa-east-1")), windows.profiles)
  }

  @Test
  fun skipsMalformedLinesAndMergesARepeatedSection() {
    val (read, skipped) = AwsConfig.parse(fixture("malformed"))
    assertEquals(listOf(1, 4, 8), skipped)
    assertEquals(mapOf("region" to "us-east-2", "sso_start_url" to "https://example.awsapps.com/start"), read.profiles["ok"])
  }

  @Test
  fun aSectionWithACommentKeepsItsSettingsToItself() {
    val read = AwsConfig.parse("[default]\naws_access_key_id = AKIDDEFAULT\naws_secret_access_key = one\n[prod]  # careful [here]\naws_access_key_id = AKIDPROD\naws_secret_access_key = two\n")
    assertEquals(emptyList<Int>(), read.skipped)
    assertEquals("AKIDDEFAULT", (read.config.way("default") as AwsWay.Keys).keys.accessKeyId)
    assertEquals("AKIDPROD", (read.config.way("prod") as AwsWay.Keys).keys.accessKeyId)
    assertEquals(PastedConfig.AWS, PastedConfig.of("[profile prod] ; careful\nregion = eu-west-3\n"))
  }

  @Test
  fun theSettingsUnderAnUnreadableSectionGoToNoProfile() {
    val read = AwsConfig.parse("[profile ok]\nregion = eu-west-3\n[profile broken\nregion = us-east-1\n[]\nregion = us-east-2\n")
    assertEquals(listOf(3, 4, 5, 6), read.skipped)
    assertEquals(mapOf("ok" to mapOf("region" to "eu-west-3")), read.config.profiles)
  }

  @Test
  fun aNameWithASpaceIsWrittenInQuotesInTheConfigFileOnly() {
    val read = AwsConfig.parse("[profile 'my team']\nregion = eu-west-3\n[profile \"other team\"]\nregion = eu-west-1\n" + AwsConfig.CREDENTIALS_MARK + "\n[my team]\naws_access_key_id = AKIDTEAM\naws_secret_access_key = one\n").config
    assertEquals(listOf("my team", "other team"), read.names)
    assertEquals(AwsWay.Keys("my team", AwsKeys("AKIDTEAM", "one", null), null, "eu-west-3"), read.way("my team"))
  }

  @Test
  fun theKeysOfAConfigFileGoWithItWhenItIsImportedAgain() {
    fun file(key: String) = AwsConfig.parse("[profile dev]\naws_access_key_id = $key\naws_secret_access_key = one\n").config
    val again = file("AKIDNEW").over(file("AKIDOLD"))
    assertEquals("AKIDNEW", (again.way("dev") as AwsWay.Keys).keys.accessKeyId)
    assertEquals(listOf("dev"), again.withKeys)
    // The credentials file wins, whichever comes last.
    val credentials = AwsConfig.parse("[dev]\naws_access_key_id = AKIDFILE\naws_secret_access_key = two\n").config
    assertEquals("AKIDFILE", (credentials.over(again).way("dev") as AwsWay.Keys).keys.accessKeyId)
    assertEquals("AKIDFILE", (again.over(credentials).way("dev") as AwsWay.Keys).keys.accessKeyId)
    // Stored by a version that kept those keys with the ones of the credentials file.
    val older = AwsConfig(profiles = mapOf("dev" to emptyMap()), credentials = mapOf("dev" to mapOf("aws_access_key_id" to "AKIDOLD", "aws_secret_access_key" to "one")), hasConfig = true)
    assertEquals("AKIDOLD", (older.way("dev") as AwsWay.Keys).keys.accessKeyId)
    assertEquals("AKIDNEW", (file("AKIDNEW").over(older).way("dev") as AwsWay.Keys).keys.accessKeyId)
  }

  @Test
  fun anSsoSessionProfileGoesToIdentityCenter() {
    assertEquals(AwsWay.Sso("dev", "https://example.awsapps.com/start", "eu-west-1", "123456789012", "ReadOnly", "us-west-2", null), config.way("dev"))
    // The region the kubeconfig gives wins over the profile's.
    assertEquals("eu-north-1", (config.way("dev", clusterRegion = "eu-north-1") as AwsWay.Sso).region)
  }

  @Test
  fun aLegacySsoProfileGoesToIdentityCenter() {
    assertEquals(AwsWay.Sso("legacy", "https://example.awsapps.com/start#/", "us-east-1", "123456789012", "Admin", null, null), config.way("legacy"))
  }

  @Test
  fun aRoleWithAnIdentityCenterSourceIsAssumedWithItsCredentials() {
    assertEquals(
      AwsWay.Sso("prod-admin", "https://example.awsapps.com/start", "eu-west-1", "123456789012", "ReadOnly", "us-west-2", "arn:aws:iam::210987654321:role/eks-admin"),
      config.way("prod-admin"),
    )
  }

  @Test
  fun anAccessKeyOfTheCredentialsFileIsMissingUntilItIsImported() {
    assertEquals(AwsWay.MissingKeys("ci", "keys", "arn:aws:iam::123456789012:role/ci-viewer", "eu-central-1"), config.way("ci"))
    assertEquals(AwsWay.MissingKeys("keys", "keys", null, "eu-central-1"), config.way("keys"))
    assertEquals(AwsWay.Keys("ci", keysKey, "arn:aws:iam::123456789012:role/ci-viewer", "eu-central-1"), both.way("ci"))
    assertEquals(listOf("default", "keys"), both.withKeys)
    assertEquals("eu-west-3", (both.way("default") as AwsWay.Keys).region)
  }

  @Test
  fun theRoleOfTheKubeconfigIsAssumedOnTopOfTheProfile() {
    assertEquals("arn:aws:iam::123456789012:role/extra", (config.way("dev", extraRole = "arn:aws:iam::123456789012:role/extra") as AwsWay.Sso).roleArn)
    assertEquals(
      "Profile ci assumes a role and the kubeconfig asks for another on top of it (arn:aws:iam::123456789012:role/other). Lookout assumes one role only.",
      why(both.way("ci", extraRole = "arn:aws:iam::123456789012:role/other")),
    )
    // The same role named twice is one role.
    assertEquals("arn:aws:iam::123456789012:role/ci-viewer", (both.way("ci", extraRole = "arn:aws:iam::123456789012:role/ci-viewer") as AwsWay.Keys).roleArn)
  }

  @Test
  fun whatAPhoneCannotDoIsSaid() {
    assertEquals("Profile vault gets its credentials from a program (credential_process), which this device cannot run.", why(config.way("vault")))
    assertEquals(
      "Profile ec2 assumes its role with the credentials of the machine it runs on (credential_source Ec2InstanceMetadata), which this device does not have.",
      why(config.way("ec2")),
    )
    assertEquals("Profile chain assumes its role with profile ci, which assumes a role itself. Lookout assumes one role only.", why(config.way("chain")))
    assertEquals("Profile lost names the sso-session nowhere, which is not in the imported config.", why(config.way("lost")))
    assertEquals("Profile login-only names no account and role of IAM Identity Center (sso_account_id, sso_role_name).", why(config.way("login-only")))
    assertNull(config.way("absent"))
  }

  @Test
  fun moreProfileShapes() {
    val text =
      """
      [profile self]
      role_arn = arn:aws:iam::123456789012:role/self
      source_profile = self
      aws_access_key_id = AKIDEXAMPLE
      aws_secret_access_key = secret
      [profile orphan]
      role_arn = arn:aws:iam::123456789012:role/orphan
      [profile far]
      role_arn = arn:aws:iam::123456789012:role/far
      source_profile = elsewhere
      [profile web]
      role_arn = arn:aws:iam::123456789012:role/web
      web_identity_token_file = /var/run/token
      [profile ext]
      role_arn = arn:aws:iam::123456789012:role/ext
      source_profile = lasting
      external_id = abc
      [profile lasting]
      aws_access_key_id = AKIDEXAMPLE
      aws_secret_access_key = secret
      [profile half]
      sso_start_url = https://example.awsapps.com/start
      sso_account_id = 123456789012
      sso_role_name = ReadOnly
      [profile session]
      login_session = arn:aws:iam::123456789012:user/ada
      """
        .trimIndent()
    val read = AwsConfig.parse(text).config
    // Keys written in the config file count, and a profile may be its own source.
    assertEquals(AwsWay.Keys("self", AwsKeys("AKIDEXAMPLE", "secret", null), "arn:aws:iam::123456789012:role/self", null), read.way("self"))
    assertEquals("Profile orphan has a role_arn but no source_profile to assume it with.", why(read.way("orphan")))
    assertEquals("Profile far assumes its role with profile elsewhere, which is not in the imported files.", why(read.way("far")))
    assertEquals("Profile web signs in with a web identity token file, which lives on the machine that runs it.", why(read.way("web")))
    assertEquals(AwsWay.Keys("ext", AwsKeys("AKIDEXAMPLE", "secret", null), "arn:aws:iam::123456789012:role/ext", null, externalId = "abc"), read.way("ext"))
    assertEquals("Profile session signs in with aws login, whose session stays on the machine that ran it.", why(read.way("session")))
    assertEquals("Profile half lacks the start URL or the region of IAM Identity Center (sso_start_url, sso_region).", why(read.way("half")))
  }

  @Test
  fun aRoleAsksForACodeOfTheKeysUserAndForItsExternalId() {
    val serial = "arn:aws:iam::123456789012:mfa/ada"
    val role = "arn:aws:iam::123456789012:role/needs-mfa"
    assertEquals(AwsWay.MissingKeys("mfa", "keys", role, "eu-central-1", mfaSerial = serial), config.way("mfa"))
    // A temporary key opens no session with a code: it is used as it is.
    assertEquals(AwsWay.Keys("mfa", keysKey, role, "eu-central-1"), both.way("mfa"))
    val text =
      """
      [profile own]
      role_arn = $role
      source_profile = own
      mfa_serial = $serial
      external_id = abc
      aws_access_key_id = AKIDEXAMPLE
      aws_secret_access_key = secret
      [profile portal]
      sso_start_url = https://example.awsapps.com/start
      sso_region = eu-west-1
      sso_account_id = 123456789012
      sso_role_name = ReadOnly
      [profile given]
      role_arn = $role
      source_profile = portal
      external_id = abc
      [profile coded]
      role_arn = $role
      source_profile = portal
      mfa_serial = $serial
      [profile serial-only]
      mfa_serial = $serial
      aws_access_key_id = AKIDEXAMPLE
      aws_secret_access_key = secret
      """
        .trimIndent()
    val read = AwsConfig.parse(text).config
    val key = AwsKeys("AKIDEXAMPLE", "secret", null)
    assertEquals(AwsWay.Keys("own", key, role, null, externalId = "abc", mfaSerial = serial), read.way("own"))
    assertEquals("abc", (read.way("given") as AwsWay.Sso).externalId)
    assertEquals("Profile coded asks for an MFA code (mfa_serial) with profile portal, which signs in at IAM Identity Center: AWS takes a code with an access key only.", why(read.way("coded")))
    // Without a role the AWS CLI asks for no code.
    assertEquals(AwsWay.Keys("serial-only", key, null, null), read.way("serial-only"))
  }

  @Test
  fun aCredentialsFileAloneIsToldApart() {
    val keys = AwsConfig.parse(fixture("credentials")).config
    assertFalse(keys.hasConfig)
    assertTrue(keys.hasCredentials)
    assertEquals(AwsWay.Keys("keys", keysKey, null, null), keys.way("keys"))
    // With the credentials file in, a profile without a key has nothing to sign in with.
    assertEquals("Profile keys holds no credentials: no access key, IAM Identity Center or role.", why(AwsConfig.parse(fixture("config") + "\n" + AwsConfig.CREDENTIALS_MARK + "\n").config.way("keys")))
  }

  @Test
  fun aFileImportedAloneReplacesOnlyItsPart() {
    val keysOnly = AwsConfig.parse(fixture("credentials")).config
    val again = config.over(both)
    assertEquals(both.credentials, again.credentials)
    assertTrue(again.hasCredentials)
    val newKeys = keysOnly.over(config)
    assertEquals(config.profiles, newKeys.profiles)
    assertEquals(keysOnly.credentials, newKeys.credentials)
    assertEquals(config, config.over(null))
  }

  @Test
  fun neverPrintsAValueAndSurvivesStorage() {
    assertFalse(both.toString().contains("EXAMPLE"))
    assertFalse(both.way("ci").toString().contains("EXAMPLE"))
    assertEquals("AwsKeys(<redacted>)", keysKey.toString())
    val json = Json.encodeToString(AwsConfig.serializer(), both)
    assertEquals(both, Json.decodeFromString(AwsConfig.serializer(), json))
  }

  @Test
  fun pastedAwsFilesAreRecognized() {
    assertEquals(PastedConfig.AWS, PastedConfig.of(fixture("config")))
    assertEquals(PastedConfig.AWS, PastedConfig.of(fixture("credentials")))
    assertEquals(PastedConfig.AWS, PastedConfig.of("[default]\nregion = eu-west-3\n"))
    assertEquals(PastedConfig.UNKNOWN, PastedConfig.of("[server]\nport = 80\n"))
    assertEquals(PastedConfig.KUBECONFIG, PastedConfig.of("apiVersion: v1\nkind: Config\nclusters: []\n"))
  }
}
