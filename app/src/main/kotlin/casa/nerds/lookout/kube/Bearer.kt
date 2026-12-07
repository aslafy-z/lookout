package casa.nerds.lookout.kube

/**
 * The token every request to the API server carries, for a user that signs in rather than
 * holding a credential in the kubeconfig. [rejected] is the token a 401 just answered, to get
 * another one.
 */
fun interface Bearer {
  fun token(rejected: String?): String
}
