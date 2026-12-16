#!/usr/bin/env bash
set -euo pipefail

expected_auth=${1:?expected SUPABASE_AUTH_ENABLED true or false}
if [[ "$expected_auth" != true && "$expected_auth" != false ]]; then
  echo "Expected true or false" >&2
  exit 2
fi

source_project="$(pwd)"
temp_project="$(mktemp -d)"
trap 'rm -rf "$temp_project"' EXIT

# Copy tracked source plus intentional untracked files into an isolated project.
# Ignored local.properties, local build outputs, and user credentials are omitted.
git -C "$source_project" ls-files --cached --others --exclude-standard -z > "$temp_project/.file-list"
while IFS= read -r -d '' source_file; do
  if [[ -e "$source_project/$source_file" ]]; then
    printf '%s\0' "$source_file"
  fi
done < "$temp_project/.file-list" > "$temp_project/.existing-file-list"
tar -C "$source_project" --null -T "$temp_project/.existing-file-list" -cf - |
  tar -xf - -C "$temp_project"
rm -f "$temp_project/.file-list" "$temp_project/.existing-file-list"

sdk_dir="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$sdk_dir" && -f "$source_project/local.properties" ]]; then
  sdk_dir=$(sed -n 's/^sdk\.dir=//p' "$source_project/local.properties" | head -n 1)
fi
if [[ -n "$sdk_dir" ]]; then
  export ANDROID_HOME="$sdk_dir"
  export ANDROID_SDK_ROOT="$sdk_dir"
fi

cd "$temp_project"
local_properties="$temp_project/local.properties"

write_fixture() {
  local auth_value=$1
  cat > "$local_properties" <<EOF
MAPS_API_KEY=ci-dummy-maps-key
SUPABASE_AUTH_ENABLED=$auth_value
SUPABASE_URL=http://10.0.2.2
SUPABASE_PUBLISHABLE_KEY=sb_publishable_ci_dummy
EOF
}

assert_generated_config() {
  local expected=$1
  local app_config=app/build/generated/source/buildConfig/debug/com/ppm/selat/BuildConfig.java
  local core_config=core/build/generated/source/buildConfig/debug/com/ppm/selat/core/BuildConfig.java
  for file in "$app_config" "$core_config"; do
    grep -Eq "public static final boolean SUPABASE_AUTH_ENABLED = ${expected};" "$file"
  done
  grep -Eq 'public static final String SUPABASE_URL' "$app_config"
  grep -Eq 'public static final String SUPABASE_PUBLISHABLE_KEY' "$app_config"
  ! grep -Eq 'public static final String (SUPABASE_URL|SUPABASE_PUBLISHABLE_KEY)' "$core_config"
}

# The Google Maps Secrets plugin previously rewrote local.properties fields.
write_fixture "$expected_auth"
./gradlew --no-daemon :app:generateDebugBuildConfig :core:generateDebugBuildConfig
assert_generated_config "$expected_auth"

# Repeat through Gradle properties and the environment; app and core must agree.
rm -f "$local_properties"
if [[ "$expected_auth" == true ]]; then
  ./gradlew --no-daemon :app:generateDebugBuildConfig :core:generateDebugBuildConfig \
    -PSUPABASE_AUTH_ENABLED=true -PSUPABASE_URL=http://10.0.2.2 \
    -PSUPABASE_PUBLISHABLE_KEY=sb_publishable_ci_dummy
else
  ./gradlew --no-daemon :app:generateDebugBuildConfig :core:generateDebugBuildConfig \
    -PSUPABASE_AUTH_ENABLED=false
fi
assert_generated_config "$expected_auth"

if [[ "$expected_auth" == true ]]; then
  SUPABASE_AUTH_ENABLED=true SUPABASE_URL=http://10.0.2.2 \
    SUPABASE_PUBLISHABLE_KEY=sb_publishable_ci_dummy \
    ./gradlew --no-daemon :app:generateDebugBuildConfig :core:generateDebugBuildConfig
  assert_generated_config true

  failure_log="$(mktemp)"
  # A GitHub Actions job may export the matrix URL and key. Remove inherited
  # values so the negative case proves fail-closed behavior in isolation.
  if env -u SUPABASE_AUTH_ENABLED -u SUPABASE_URL -u SUPABASE_PUBLISHABLE_KEY \
      ./gradlew --no-daemon :app:generateDebugBuildConfig \
      -PSUPABASE_AUTH_ENABLED=true -PSUPABASE_URL= -PSUPABASE_PUBLISHABLE_KEY= > "$failure_log" 2>&1; then
    rm -f "$failure_log"
    echo "Supabase enabled without URL/key unexpectedly configured" >&2
    exit 1
  fi
  if ! grep -q 'SUPABASE_AUTH_ENABLED requires SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY' "$failure_log"; then
    cat "$failure_log" >&2
    rm -f "$failure_log"
    echo "Supabase missing-configuration case failed for an unexpected reason" >&2
    exit 1
  fi
  rm -f "$failure_log"
else
  env -u SUPABASE_AUTH_ENABLED -u SUPABASE_URL -u SUPABASE_PUBLISHABLE_KEY \
    ./gradlew --no-daemon :app:generateDebugBuildConfig :core:generateDebugBuildConfig
  assert_generated_config false
fi

echo "PASS BuildConfig source precedence, generated types, and missing configuration guard"
