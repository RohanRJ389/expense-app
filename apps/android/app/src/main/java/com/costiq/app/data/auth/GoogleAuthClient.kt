package com.costiq.app.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.costiq.app.BuildConfig
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import io.github.jan.supabase.exceptions.RestException
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

private const val TAG = "GoogleAuth"

/** A successful Google sign-in — [rawNonce] must be passed straight through to Supabase's IDToken.Config.nonce. */
data class GoogleIdTokenResult(val idToken: String, val rawNonce: String)

/**
 * Runs Credential Manager's Google Sign-In flow. [context] must resolve to an
 * [Activity] — Credential Manager's picker UI is attached to it; an Application
 * context throws.
 *
 * Prefers [GetSignInWithGoogleOption] (the explicit "Sign in with Google" button
 * flow). Falls back to [GetGoogleIdOption] when that returns [NoCredentialException],
 * which can happen on some devices / Play services versions even with an account.
 */
@OptIn(ExperimentalStdlibApi::class)
suspend fun requestGoogleIdToken(context: Context): GoogleIdTokenResult {
    val activity = context.findActivity()
        ?: error("Google sign-in needs an Activity context")

    val clientId = BuildConfig.GOOGLE_WEB_CLIENT_ID
    if (clientId.isBlank()) {
        error("GOOGLE_WEB_CLIENT_ID is empty — set it in apps/android/local.properties")
    }

    val rawNonce = UUID.randomUUID().toString()
    val hashedNonce = MessageDigest
        .getInstance("SHA-256")
        .digest(rawNonce.toByteArray(Charsets.UTF_8))
        .toHexString()

    val manager = CredentialManager.create(activity)

    return try {
        requestWith(manager, activity, signInWithGoogleRequest(clientId, hashedNonce), rawNonce)
    } catch (e: NoCredentialException) {
        Log.w(TAG, "Sign-in-with-Google returned no credential; trying Google ID option", e)
        requestWith(manager, activity, googleIdRequest(clientId, hashedNonce), rawNonce)
    }
}

private fun signInWithGoogleRequest(clientId: String, hashedNonce: String): GetCredentialRequest =
    GetCredentialRequest.Builder()
        .addCredentialOption(
            GetSignInWithGoogleOption.Builder(clientId)
                .setNonce(hashedNonce)
                .build(),
        )
        .build()

private fun googleIdRequest(clientId: String, hashedNonce: String): GetCredentialRequest =
    GetCredentialRequest.Builder()
        .addCredentialOption(
            GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setAutoSelectEnabled(false)
                .setServerClientId(clientId)
                .setNonce(hashedNonce)
                .build(),
        )
        .build()

private suspend fun requestWith(
    manager: CredentialManager,
    activity: Activity,
    request: GetCredentialRequest,
    rawNonce: String,
): GoogleIdTokenResult {
    val credential = manager.getCredential(activity, request).credential
    if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        error("Unexpected credential type from Credential Manager: ${credential.type}")
    }
    val idToken = try {
        GoogleIdTokenCredential.createFrom(credential.data).idToken
    } catch (e: GoogleIdTokenParsingException) {
        error("Couldn't parse Google ID token: ${e.message}")
    }
    return GoogleIdTokenResult(idToken, rawNonce)
}

/** Walk ContextWrappers (theme, Compose) until we find the host Activity. */
fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

/**
 * Turns a failed Google sign-in into something the user (and you, reading
 * logcat under the "GoogleAuth" tag) can act on. Previously every failure was
 * collapsed into one generic message, which made the actual cause — usually a
 * Google Cloud / Supabase configuration mismatch — impossible to see.
 */
fun googleSignInErrorMessage(e: Throwable): String {
    Log.e(TAG, "Google sign-in failed", e)
    return when (e) {
        is GetCredentialCancellationException ->
            // Caller should clear loading without showing this; kept for completeness.
            ""
        is NoCredentialException ->
            "No Google account is available on this device. Add one in Settings → Google and try again."
        is GetCredentialProviderConfigurationException, is GetCredentialUnsupportedException ->
            "Google sign-in isn't set up for this app build. Add an Android OAuth client " +
                "(package ${BuildConfig.APPLICATION_ID}) with this build's SHA-1 in Google Cloud, " +
                "and use the Web client ID in Supabase + GOOGLE_WEB_CLIENT_ID."
        is RestException ->
            "Google sign-in was rejected (${e.error}). Confirm Supabase's Google provider " +
                "uses the same Web client ID as GOOGLE_WEB_CLIENT_ID."
        is IOException ->
            "Couldn't reach the server. Check your connection and try again."
        is IllegalStateException ->
            e.message?.takeIf { it.isNotBlank() } ?: "Couldn't sign in with Google."
        else -> "Couldn't sign in with Google."
    }
}
