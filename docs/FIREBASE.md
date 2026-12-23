# Connecting Template Flex to Firebase

The app talks to storage only through two interfaces in `data/creator/Repositories.kt`:

- `AccountRepository`   (profile, creator mode, sign out)
- `TemplateRepository`  (feed, my templates, publish, delete, recordUse)

Today `ServiceLocator.init()` wires them to `LocalAccountRepository` / `LocalTemplateRepository`
(DataStore + bundled sample templates). To go live, write Firebase versions and swap them in there.
No UI code changes are needed.

## 1. Project setup
1. Create a Firebase project, add an Android app with package `com.aiediting.promax2`.
2. Put `google-services.json` in `app/`.
3. Add the Google Services Gradle plugin and these dependencies (use the Firebase BoM):
   `firebase-auth-ktx`, `firebase-firestore-ktx`, `firebase-storage-ktx`, `kotlinx-coroutines-play-services`.
4. Enable Authentication (Google and/or Email), Firestore, and Storage in the console.

## 2. Suggested Firestore schema
```
creators/{uid}      name, username, bio, avatarUrl, followers, isCreator, createdAt
templates/{id}      title, creatorId, creatorName, creatorUsername, creatorAvatarUrl, tags[],
                    aspect, resolution, filter, effect, brightness, contrast, saturation,
                    aiEnhance, aiDenoise, slots[], overlays[], beats[], coverUrl, uses, createdAt
```
`Template.toJson()` / `JSONObject.toTemplate()` in `CreatorModels.kt` already produce exactly this
structure; convert it to a Firestore map, or reuse it as a single JSON string field.

## 3. Mapping the interfaces
| Interface member            | Firebase implementation |
|-----------------------------|-------------------------|
| `profile`                   | `FirebaseAuth` state listener + snapshot listener on `creators/{uid}` |
| `saveProfile`, `setCreatorMode` | `set` / `update` on `creators/{uid}`; upload avatar to Storage `avatars/{uid}.jpg` |
| `signOut`                   | `FirebaseAuth.signOut()` |
| `feed()`                    | snapshot listener on `templates` ordered by `uses` desc |
| `myTemplates(creatorId)`    | same query with `whereEqualTo("creatorId", creatorId)` |
| `publish`                   | upload cover and every non-replaceable clip to Storage, replace local URIs with download URLs, then `set` the document |
| `recordUse`                 | `update(templateId, "uses", FieldValue.increment(1))` |

Fixed (non-replaceable) clips and covers currently keep local `content://` URIs, which only work on
the device that published them. Uploading them to Storage in `publish` is the one required change
before sharing between users.

## 4. Security rules
Enable Authentication -> Anonymous, Firestore and Storage.
```
// Firestore
match /creators/{uid} { allow read: if true; allow write: if request.auth.uid == uid; }
match /templates/{id} {
  allow read: if true;
  allow create: if request.auth != null && request.resource.data.owner == request.auth.uid;
  allow update: if request.auth != null && (resource.data.owner == request.auth.uid ||
    (request.resource.data.diff(resource.data).affectedKeys().hasOnly(['uses'])
      && request.resource.data.uses == resource.data.uses + 1));
  allow delete: if request.auth != null && resource.data.owner == request.auth.uid;
}
// Storage
match /{root}/{uid}/{path=**} {
  allow read: if root in ['templates', 'avatars'];
  allow write: if root in ['templates', 'avatars'] && request.auth.uid == uid;
}
```

## 5. Wiring
`ServiceLocator.init` uses `FirebaseRepositories.kt` when `google-services.json` is present, else local.

Gradle (`app/build.gradle.kts`; declare the plugin `com.google.gms.google-services` 4.4.2 `apply false` in the root file):
```
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")
dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-storage")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
}
```
