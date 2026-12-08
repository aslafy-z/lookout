package casa.nerds.lookout.update

/** When opening Lookout starts the install of a downloaded release by itself. */
internal object InstallOnOpen {
  /**
   * Whether an open of Lookout starts the install of [release], downloaded and verified: with
   * automatic updates on, a toast not [dismissed] for it, and at most once per release per process
   * start, [asked] being the release an earlier open of this process already started. A return
   * from Recents, from Home or from Android's prompt then leaves it to the toast and the
   * notification.
   */
  fun due(release: ReleaseManifest, automatic: Boolean, dismissed: Long, asked: Long?): Boolean =
    automatic && release.versionCode != dismissed && release.versionCode != asked
}
