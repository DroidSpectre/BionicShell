#!/usr/bin/env bash
set -euo pipefail

BPM_NAME="bpm"
BPM_VERSION="0.1.0"
BIP="${BPM_HOME:-${HOME:-/data/data/com.bionic.shell/files}/.bpm}"
PREFIX="${BPM_PREFIX:-$HOME/usr}"
# Config + DB live inside the prefix (dpkg-style): a prebuilt prefix
# can seed them truthfully, and they wipe/upgrade with the prefix.
CONFIG="${PREFIX}/etc/bpm/config.json"
DB="${PREFIX}/var/lib/bpm/db.json"
CACHE="${BIP}/cache"
TMP="${BIP}/tmp"
BACKUP="${BIP}/backup"
TRUST="${BIP}/trust"
INDEX_CACHE="${CACHE}/index.json"
SIG_CACHE="${CACHE}/index.json.sig"
INDEX_META="${CACHE}/index.meta.json"
LOCK="${BIP}/lock"
JOURNAL="${BIP}/install.journal"
DB_JOURNAL="${BIP}/db.journal"
DEFAULT_CHANNEL="stable"
DEFAULT_ARCH="arm64-v8a"
DEFAULT_ABI="bionic"
DEFAULT_REPO_URL="file://$HOME/usr/etc/bpm/repo"
BPM_SHELL="${BPM_SHELL:-/system/bin/sh}"

declare -A BIP_VISITING

bip_native_dir() {
  local candidate=""
  if [ -n "${BIONICSHELL_NATIVE:-}" ] && [ -f "${BIONICSHELL_NATIVE}/liblauncher.so" ]; then
    echo "${BIONICSHELL_NATIVE}"
    return 0
  fi
  if [ -f "$PREFIX/etc/bpm/native-dir" ]; then
    IFS= read -r candidate < "$PREFIX/etc/bpm/native-dir" || true
    if [ -n "$candidate" ] && [ -f "$candidate/liblauncher.so" ]; then
      echo "$candidate"
      return 0
    fi
  fi
  return 1
}

bip_tool() {
  local name="$1"
  shift
  local native host_tool
  if [ -f "$PREFIX/bin/bionic" ]; then
    "$BPM_SHELL" "$PREFIX/bin/bionic" "$PREFIX/bin/$name" "$@"
  elif native=$(bip_native_dir); then
    "$native/liblauncher.so" bionic "$PREFIX/bin/$name" "$@"
  elif [ -f "$PREFIX/libexec/$name" ]; then
    "$BPM_SHELL" "$PREFIX/libexec/$name" "$@"
  else
    if [ -f "$PREFIX/bin/$name" ]; then
      bip_die "cannot run $name: launcher unavailable for app-data tool (run bpm doctor)"
    fi
    host_tool=$(type -P "$name" 2>/dev/null || true)
    if [ -n "$host_tool" ] && [ "$host_tool" != "$PREFIX/bin/$name" ]; then
      command "$name" "$@"
    else
      bip_die "cannot run $name: no launcher or libexec wrapper (run bpm doctor)"
    fi
  fi
}

jq() { bip_tool jq "$@"; }
curl() { bip_tool curl "$@"; }
openssl() { bip_tool openssl "$@"; }

bip_die() { echo "bpm: $*" >&2; exit 1; }
bip_log() { echo "bpm: $*"; }

bip_normalize_config() {
  # Seeded configs may carry literal $HOME/$PREFIX/RELATIVE templates
  # (generator cannot know the device prefix path). Expand in place
  # with pure shell string substitution -- no jq/grep dependency, so a
  # broken tool launcher cannot block the repair (device failure mode).
  # RELATIVE in a file:// URL means "relative to $PREFIX".
  [ -f "$CONFIG" ] || return 0
  local line out="" changed=0
  while IFS= read -r line || [ -n "$line" ]; do
    local orig="$line"
    line="${line//\$HOME/$HOME}"
    line="${line//\$PREFIX/$PREFIX}"
    line="${line//file:\/\/RELATIVE/file://$PREFIX}"
    line="${line//\"etc\/bpm\/public.pem\"/\"$PREFIX\/etc\/bpm\/public.pem\"}"
    [ "$line" != "$orig" ] && changed=1
    out="${out:+$out
}$line"
  done < "$CONFIG"
  if [ "$changed" = 1 ]; then
    printf '%s\n' "$out" > "${CONFIG}.tmp"
    mv "${CONFIG}.tmp" "$CONFIG"
  fi
}

bip_init() {
  mkdir -p "$BIP" "$CACHE" "$TMP" "$BACKUP" "$TRUST" "$(dirname "$CONFIG")" "$(dirname "$DB")"
  # CA bundle: curl/openssl ignore the prefix bundle by default
  # (compiled-in system paths do not exist in the app sandbox).
  local _ca="$PREFIX/etc/ssl/certs/ca-certificates.crt"
  if [ -f "$_ca" ]; then
    export SSL_CERT_FILE="$_ca"
    export CURL_CA_BUNDLE="$_ca"
  fi
  if [ ! -s "$CONFIG" ]; then
    local repo_url="$DEFAULT_REPO_URL"
    if [ ! -f "${DEFAULT_REPO_URL#file://}/stable/arm64-v8a/bionic/index.json" ]; then
      repo_url="file:///sdcard/Download/BionicShell_File_Cabinet/repo"
    fi
    cat > "$CONFIG" <<EOF
{"format":1,"default_repo":"bionicshell","repos":[{"name":"bionicshell","url":"${repo_url}","channel":"${DEFAULT_CHANNEL}","arch":"${DEFAULT_ARCH}","abi":"${DEFAULT_ABI}"}],"trust_keys":["${PREFIX}/etc/bpm/public.pem"]}
EOF
  fi
  bip_normalize_config
  if [ ! -f "$DB" ]; then
    echo '{"format":1,"packages":{}}' > "$DB"
  fi
  if [ -f "$JOURNAL" ]; then
    bip_rollback
  fi
}

bip_rollback() {
  [ -f "$JOURNAL" ] || return 0
  local kind dest backup
  while IFS=$'\t' read -r kind dest backup; do
    [ -n "$kind" ] || continue
    case "$kind" in
      NEW)
        rm -f "$dest"
        ;;
      OVERWRITE)
        if [ -n "$backup" ] && [ -f "$backup" ]; then
          mkdir -p "$(dirname "$dest")"
          cp -a "$backup" "$dest"
        else
          rm -f "$dest"
        fi
        ;;
    esac
  done < "$JOURNAL"
  rm -f "$JOURNAL"
  if [ -f "$DB_JOURNAL" ]; then
    mv "$DB_JOURNAL" "$DB"
  fi
  bip_log "recovered from interrupted install"
}

bip_acquire_lock() {
  if [ -f "$LOCK" ]; then
    local pid
    pid=$(cat "$LOCK" 2>/dev/null || true)
    if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
      bip_die "another bpm process is running (pid $pid)"
    fi
  fi
  echo "$$" > "$LOCK"
  trap 'rc=$?; if [ -f "$JOURNAL" ]; then bip_rollback || true; fi; rm -f "$LOCK"; exit $rc' EXIT
}

bip_release_lock() {
  rm -f "$LOCK"
  trap - EXIT
}

bip_fetch() {
  local url="$1"
  local dest="$2"
  case "$url" in
    file://*)
      cp "${url#file://}" "$dest"
      ;;
    /*)
      cp "$url" "$dest"
      ;;
    http://*|https://*)
      curl -fsSL "$url" -o "$dest"
      ;;
    *)
      bip_die "unsupported URL: $url"
      ;;
  esac
}

bip_tar_extract() {
  local archive="$1"
  local destination="$2"
  tar_help=$(tar --help 2>&1 || true)
  case "$tar_help" in
    *--zstd*) tar --zstd -xf "$archive" -C "$destination" ;;
    *) tar -Zxf "$archive" -C "$destination" ;;
  esac
}

bip_ensure_zstd_link() {
  local native
  native=$(bip_native_dir) || return 0
  if [ -f "$native/libzstd.so" ]; then
    mkdir -p "$PREFIX/bin"
    rm -f "$PREFIX/bin/zstd"
    ln -s "$native/libzstd.so" "$PREFIX/bin/zstd"
  fi
  return 0
}

bip_repo_json() {
  local name="${1:-$(jq -r .default_repo "$CONFIG")}"
  [ -n "$name" ] || bip_die "no default repository configured"
  local repos
  repos=$(jq -c --arg n "$name" '.repos[] | select(.name == $n)' "$CONFIG")
  if [ "$repos" = "null" ] || [ -z "$repos" ]; then
    bip_die "repository not found: $name"
  fi
  echo "$repos"
}

bip_repo_url() { bip_repo_json "$1" | jq -r .url; }
bip_repo_channel() { bip_repo_json "$1" | jq -r .channel; }
bip_repo_arch() { bip_repo_json "$1" | jq -r .arch; }
bip_repo_abi() { bip_repo_json "$1" | jq -r .abi; }

bip_index_url() {
  local name="${1:-$(jq -r .default_repo "$CONFIG")}"
  local base channel arch abi
  base=$(bip_repo_url "$name")
  base="${base%/}"
  channel=$(bip_repo_channel "$name")
  arch=$(bip_repo_arch "$name")
  abi=$(bip_repo_abi "$name")
  echo "${base}/${channel}/${arch}/${abi}/index.json"
}

bip_trust_key() {
  local candidate
  for candidate in "${BPM_PUBKEY:-}" $(jq -r '.trust_keys[]?' "$CONFIG") \
      "${PREFIX}/etc/bpm/public.pem" "${BIP}/trust/public.pem" \
      "${BIP}/trust/bionicshell-2026.pub.pem"; do
    if [ -n "$candidate" ] && [ -f "$candidate" ]; then
      echo "$candidate"
      return 0
    fi
  done
  bip_die "no trust key found; set trust_keys in $CONFIG or BPM_PUBKEY"
}

bip_verify_index() {
  local index="$1"
  local sig="$2"
  openssl dgst -sha256 -verify "$(bip_trust_key)" -signature "$sig" "$index" > /dev/null 2>&1
}

bip_update() {
  local repo_name="${1:-$(jq -r .default_repo "$CONFIG")}"
  [ -n "$repo_name" ] || bip_die "no default repository configured"
  local index_url sig_url index_tmp sig_tmp
  index_url=$(bip_index_url "$repo_name")
  sig_url="${index_url}.sig"
  index_tmp="${INDEX_CACHE}.tmp"
  sig_tmp="${SIG_CACHE}.tmp"
  bip_fetch "$index_url" "$index_tmp"
  bip_fetch "$sig_url" "$sig_tmp"
  if ! bip_verify_index "$index_tmp" "$sig_tmp"; then
    rm -f "$index_tmp" "$sig_tmp"
    bip_die "repository index signature verification failed: $index_url"
  fi
  mv "$index_tmp" "$INDEX_CACHE"
  mv "$sig_tmp" "$SIG_CACHE"
  local repo_url channel arch abi
  repo_url=$(bip_repo_url "$repo_name")
  repo_url="${repo_url%/}"
  channel=$(bip_repo_channel "$repo_name")
  arch=$(bip_repo_arch "$repo_name")
  abi=$(bip_repo_abi "$repo_name")
  jq --arg repo "$repo_name" --arg base "$repo_url" --arg channel "$channel" \
     --arg arch "$arch" --arg abi "$abi" \
     '.verified = true | . + {repo:$repo, base:$base, channel:$channel, arch:$arch, abi:$abi}' \
     "$INDEX_CACHE" > "$INDEX_META"
  echo "updated ok: $index_url"
}

bip_search() {
  local term="${1:-}"
  [ -n "$term" ] || bip_die "usage: bpm search <term>"
  [ -f "$INDEX_CACHE" ] || bip_die "no cached repository index; run bpm update"
  jq -r --arg t "$term" '
    .packages[]
    | select((((.name // "") | ascii_downcase) | contains($t | ascii_downcase))
        or ((((.provides // []) | join(" ")) | ascii_downcase) | contains($t | ascii_downcase)))
    | .name
  ' "$INDEX_CACHE"
}

bip_info() {
  local name="${1:-}"
  [ -n "$name" ] || bip_die "usage: bpm info <package>"
  [ -f "$INDEX_CACHE" ] || bip_die "no cached repository index; run bpm update"
  jq -c --arg n "$name" '.packages[] | select(.name == $n)' "$INDEX_CACHE"
}

bip_list() {
  [ -f "$DB" ] || { echo "no packages installed"; return 0; }
  jq -r '.packages | keys[]' "$DB"
}

bip_is_installed() {
  local name="$1"
  [ -f "$DB" ] && [ "$(jq -r --arg n "$name" '.packages[$n] // empty' "$DB")" != "" ]
}

bip_installed_provider() {
  local dep="$1"
  local pkg
  for pkg in $(jq -r '.packages | keys[]' "$DB"); do
    if [ "$pkg" = "$dep" ] || jq -e --arg n "$pkg" --arg d "$dep" \
        '.packages[$n].provides // [] | index($d) != null' "$DB" > /dev/null 2>&1; then
      echo "$pkg"
      return 0
    fi
  done
  return 0
}

bip_package_conflicts() {
  local name="$1"
  local entry="$2"
  local conflict provider
  for conflict in $(jq -r '.conflicts[]?' <<<"$entry"); do
    provider=$(bip_installed_provider "$conflict")
    if [ -n "$provider" ] && [ "$provider" != "$name" ]; then
      bip_die "conflict: $name conflicts with installed $provider"
    fi
  done
  return 0
}

bip_file_conflicts() {
  # Hard-fail if any incoming file is already owned by a DIFFERENT
  # installed package in DB (dpkg/pacman semantics; backup alone hid
  # silent overwrites). $1 = incoming name, $2 = files list string.
  local name="$1" files_list="$2" f owner
  [ -f "$DB" ] || return 0
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    owner=$(jq -r --arg f "$f" --arg n "$name" '
      .packages | to_entries[]
      | select(.key != $n)
      | select(((.value.files // []) | index($f)) != null)
      | .key' "$DB" | head -n 1)
    if [ -n "$owner" ]; then
      bip_die "file conflict: $f owned by $owner (refusing to overwrite)"
    fi
  done <<< "$files_list"
  return 0
}

bip_resolve_provider() {
  local dep="$1"
  local direct provider
  direct=$(bip_info "$dep")
  if [ -n "$direct" ]; then
    echo "$dep"
    return 0
  fi
  provider=$(jq -r --arg d "$dep" \
    '.packages[] | select(((.provides // []) | index($d)) != null) | .name' \
    "$INDEX_CACHE" | head -n 1)
  [ -n "$provider" ] && echo "$provider"
  return 0
}

bip_install_one() {
  local name="${1:-}"
  local repo_name="${2:-$(jq -r .default_repo "$CONFIG")}"
  [ -n "$name" ] || bip_die "install: missing package name"
  if [ -n "${BIP_VISITING[$name]:-}" ]; then
    bip_die "dependency cycle at $name"
  fi
  BIP_VISITING[$name]=1

  local entry version file sha256 license depends
  entry=$(bip_info "$name")
  [ -n "$entry" ] || bip_die "package not found: $name"
  version=$(jq -r .version <<<"$entry")
  file=$(jq -r .file <<<"$entry")
  sha256=$(jq -r .sha256 <<<"$entry")
  license=$(jq -r .license <<<"$entry")
  depends=$(jq -c '.depends // []' <<<"$entry")
  bip_package_conflicts "$name" "$entry"

  if bip_is_installed "$name"; then
    local installed_version
    installed_version=$(jq -r --arg n "$name" '.packages[$n].version' "$DB")
    if [ "$installed_version" = "$version" ]; then
      unset 'BIP_VISITING[$name]'
      echo "already installed: $name $version"
      return 0
    fi
  fi

  local dep installed_dep resolved
  for dep in $(jq -r '.[]' <<<"$depends"); do
    installed_dep=$(bip_installed_provider "$dep")
    [ -n "$installed_dep" ] && continue
    resolved=$(bip_resolve_provider "$dep")
    [ -n "$resolved" ] || bip_die "cannot resolve dependency '$dep' for $name"
    bip_install_one "$resolved" "$repo_name"
  done

  local base src cache_file
  base=$(bip_repo_url "$repo_name")
  base="${base%/}"
  src="${base}/${file}"
  cache_file="${CACHE}/${name}-${version}.bpkg"

  if [ ! -f "$cache_file" ]; then
    bip_fetch "$src" "$cache_file"
  fi
  echo "$sha256  $cache_file" | sha256sum -c - > /dev/null || bip_die "sha256 mismatch: $name"

  local stage payload
  stage="${TMP}/${name}-${version}"
  payload="${stage}/payload"
  rm -rf "$stage"
  mkdir -p "$stage" "$payload"
  bip_tar_extract "$cache_file" "$stage"
  [ -f "$stage/manifest.json" ] || bip_die "missing manifest.json in $cache_file"
  [ -f "$stage/payload.tar.zst" ] || bip_die "missing payload.tar.zst in $cache_file"

  local m_format m_name m_version m_arch m_abi m_align m_license m_license_file m_sha
  m_format=$(jq -r '.format // 0' "$stage/manifest.json")
  m_name=$(jq -r '.name // empty' "$stage/manifest.json")
  m_version=$(jq -r '.version // empty' "$stage/manifest.json")
  m_arch=$(jq -r '.arch // empty' "$stage/manifest.json")
  m_abi=$(jq -r '.abi // empty' "$stage/manifest.json")
  m_align=$(jq -r '.p_align // 0' "$stage/manifest.json")
  m_license=$(jq -r '.license // empty' "$stage/manifest.json")
  m_license_file=$(jq -r '.license_file // empty' "$stage/manifest.json")
  m_sha=$(jq -r '.sha256 // empty' "$stage/manifest.json")
  [ "$m_format" = "1" ] || bip_die "unsupported manifest format: $m_format"
  [ "$m_name" = "$name" ] || bip_die "manifest name mismatch: $m_name != $name"
  [ "$m_version" = "$version" ] || bip_die "manifest version mismatch: $m_version != $version"
  [ "$m_arch" = "arm64-v8a" ] || bip_die "manifest arch mismatch: $m_arch"
  local want_abi
  want_abi=$(bip_repo_abi "$repo_name")
  [ "$m_abi" = "$want_abi" ] || bip_die "manifest abi mismatch: package=$m_abi repo=$want_abi ($name)"
  [ "$(awk -v a="$m_align" 'BEGIN { print (a >= 16384) ? 1 : 0 }')" = "1" ] \
    || bip_die "manifest p_align too small: $m_align"
  [ -n "$m_license" ] || bip_die "manifest license missing: $name"
  [ -n "$m_sha" ] || bip_die "manifest payload sha256 missing: $name"

  bip_tar_extract "$stage/payload.tar.zst" "$payload"
  [ -n "$m_license_file" ] && [ -f "$payload/$m_license_file" ] \
    || bip_die "manifest license file missing: $m_license_file"
  local payload_sha
  payload_sha=$(sha256sum "$stage/payload.tar.zst" | awk '{print $1}')
  [ "$payload_sha" = "$m_sha" ] || bip_die "payload sha256 mismatch: $name"

  local manifest_files manifest_files_list
  manifest_files=$(jq -c '.files // []' "$stage/manifest.json")
  manifest_files_list=$(jq -r '.files[]?' "$stage/manifest.json")
  local f
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    case "$f" in
      /*|*..*|*'\'*) bip_die "unsafe package path: $f" ;;
    esac
  done <<< "$manifest_files_list"

  bip_file_conflicts "$name" "$manifest_files_list"

  local backup_dir dest backup
  backup_dir="${BACKUP}/${name}/${version}"
  rm -rf "$backup_dir"
  mkdir -p "$backup_dir"
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    dest="${PREFIX}/${f}"
    backup="${backup_dir}/${f}"
    if [ -e "$dest" ] || [ -L "$dest" ]; then
      mkdir -p "$(dirname "$backup")"
      cp -a "$dest" "$backup"
      printf 'OVERWRITE\t%s\t%s\n' "$dest" "$backup" >> "$JOURNAL"
    else
      printf 'NEW\t%s\t-\n' "$dest" >> "$JOURNAL"
    fi
  done <<< "$manifest_files_list"

  cp -a "$payload/." "$PREFIX/"
  bip_ensure_zstd_link

  local manifest_provides manifest_conflicts
  manifest_provides=$(jq -c '.provides // []' "$stage/manifest.json")
  manifest_conflicts=$(jq -c '.conflicts // []' "$stage/manifest.json")
  # files list via stdin file, NOT --argjson argv: cmake-class
  # packages have >128KB of file paths, exceeding the kernel
  # single-argument limit (MAX_ARG_STRLEN) -> "Argument list too
  # long" on device (12.38 cmake reinstall failure).
  jq -s --arg n "$name" \
     --arg v "$version" \
     --arg a "$m_abi" \
     --arg r "$m_arch" \
     --arg s "$sha256" \
     --arg ps "$payload_sha" \
     --arg l "$m_license" \
     --arg at "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
     --argjson depends "$depends" \
     --argjson provides "$manifest_provides" \
     --argjson conflicts "$manifest_conflicts" \
     '.[0] as $db | .[1] as $mf
      | $db | .packages[$n] = {version:$v, abi:$a, arch:$r, sha256:$s, payload_sha256:$ps, license:$l, installed_at:$at, files:($mf.files // []), depends:$depends, provides:$provides, conflicts:$conflicts}' \
     "$DB" "$stage/manifest.json" > "$DB.tmp"
  mv "$DB.tmp" "$DB"
  unset 'BIP_VISITING[$name]'
  echo "installed $name $version"
}

bip_install() {
  local name="${1:-}"
  [ -n "$name" ] || bip_die "usage: bpm install <package>"
  [ -f "$INDEX_CACHE" ] || bip_die "no cached repository index; run bpm update"
  bip_acquire_lock
  : > "$JOURNAL"
  cp "$DB" "$DB_JOURNAL"
  bip_install_one "$name"
  rm -f "$JOURNAL" "$DB_JOURNAL"
  bip_release_lock
}

bip_remove() {
  local name="${1:-}"
  [ -n "$name" ] || bip_die "usage: bpm remove <package>"
  bip_acquire_lock
  if ! bip_is_installed "$name"; then
    rm -f "$LOCK"
    trap - EXIT
    bip_die "not installed: $name"
  fi
  local installed dep dep_provider
  for installed in $(jq -r '.packages | keys[]' "$DB"); do
    [ "$installed" = "$name" ] && continue
    for dep in $(jq -r --arg n "$installed" '.packages[$n].depends[]?' "$DB"); do
      dep_provider=$(bip_installed_provider "$dep")
      if [ "$dep_provider" = "$name" ]; then
        rm -f "$LOCK"
        trap - EXIT
        bip_die "cannot remove $name: required by $installed"
      fi
    done
  done
  local file
  # while-read (process substitution): filenames may contain spaces
  # (cmake help docs); word-splitting would mangle them into bogus
  # sub-paths (device fn-verify failure on 0.12.36).
  while IFS= read -r file; do
    [ -n "$file" ] || continue
    # Refuse to delete a path another installed package still lists.
    local other
    other=$(jq -r --arg f "$file" --arg n "$name" '
      .packages | to_entries[]
      | select(.key != $n)
      | select(((.value.files // []) | index($f)) != null)
      | .key' "$DB" | head -n 1)
    if [ -n "$other" ]; then
      rm -f "$LOCK"
      trap - EXIT
      bip_die "cannot remove $name: shared file $file also listed by $other"
    fi
    rm -f "$PREFIX/$file"
  done < <(jq -r --arg n "$name" '.packages[$n].files[]?' "$DB")
  jq --arg n "$name" 'del(.packages[$n])' "$DB" > "$DB.tmp"
  mv "$DB.tmp" "$DB"
  bip_release_lock
  echo "removed $name"
}

bip_upgrade() {
  local name="${1:-}"
  [ -f "$INDEX_CACHE" ] || bip_die "no cached repository index; run bpm update"
  bip_acquire_lock
  : > "$JOURNAL"
  cp "$DB" "$DB_JOURNAL"
  if [ -n "$name" ]; then
    bip_install_one "$name"
  else
    for name in $(jq -r '.packages | keys[]' "$DB"); do
      bip_install_one "$name"
    done
  fi
  rm -f "$JOURNAL" "$DB_JOURNAL"
  bip_release_lock
}

bip_repo_add() {
  local name="${1:-}"
  local url="${2:-}"
  [ -n "$name" ] && [ -n "$url" ] || bip_die "usage: bpm repo add <name> <url>"
  local tmp
  tmp=$(mktemp)
  jq --arg n "$name" --arg u "$url" \
    '.repos = ([.repos[] | select(.name != $n)] + [{"name":$n,"url":$u,"channel":"stable","arch":"arm64-v8a","abi":"bionic"}])' \
    "$CONFIG" > "$tmp"
  mv "$tmp" "$CONFIG"
  echo "repo added: $name $url"
}

bip_repo_remove() {
  local name="${1:-}"
  [ -n "$name" ] || bip_die "usage: bpm repo remove <name>"
  local tmp
  tmp=$(mktemp)
  jq --arg n "$name" '.repos = [.repos[] | select(.name != $n)]' "$CONFIG" > "$tmp"
  mv "$tmp" "$CONFIG"
  echo "repo removed: $name"
}

bip_repo_list() {
  jq -c '.repos[]' "$CONFIG"
}

bip_verify() {
  local name file rc=0
  [ -f "$DB" ] || { echo "no package database"; return 1; }
  for name in $(jq -r '.packages | keys[]' "$DB"); do
    # Line-wise read: spaced filenames (cmake Help docs) must not
    # word-split into bogus sub-paths.
    while IFS= read -r file; do
      [ -n "$file" ] || continue
      if [ ! -e "$PREFIX/$file" ] && [ ! -L "$PREFIX/$file" ]; then
        echo "missing: $name $file"
        rc=1
      fi
    done < <(jq -r --arg n "$name" '.packages[$n].files[]?' "$DB")
  done
  [ "$rc" -eq 0 ] && echo "verify ok"
  return "$rc"
}

bip_doctor() {
  echo "bpm doctor"
  echo "version: $BPM_NAME $BPM_VERSION"
  echo "home: $HOME"
  echo "prefix: $PREFIX"
  echo "shell: $BPM_SHELL"
  echo "BIONICSHELL_NATIVE: ${BIONICSHELL_NATIVE:-<unset>}"
  echo "BIONICSHELL_PREFIX: ${BIONICSHELL_PREFIX:-<unset>}"
  echo "BIONICSHELL_LAUNCHER: ${BIONICSHELL_LAUNCHER:-<unset>}"
  if [ -f "$PREFIX/etc/bpm/native-dir" ]; then
    echo "native-dir: $(cat "$PREFIX/etc/bpm/native-dir" 2>/dev/null)"
  else
    echo "native-dir: <missing>"
  fi
  if [ -n "${BIONICSHELL_NATIVE:-}" ] && [ -f "${BIONICSHELL_NATIVE}/liblauncher.so" ]; then
    echo "launcher: present (${BIONICSHELL_NATIVE}/liblauncher.so)"
  else
    echo "launcher: <missing>"
  fi
  if [ -f "$PREFIX/bin/bionic" ]; then
    echo "bionic wrapper: present"
  else
    echo "bionic wrapper: <missing>"
  fi
  local name path
  for name in jq curl openssl; do
    path="$PREFIX/bin/$name"
    if [ -f "$path" ]; then
      echo "$name: present ($path)"
    else
      echo "$name: missing ($path)"
    fi
    echo "external $name: $(type -P "$name" 2>/dev/null || echo none)"
  done
  echo "config: $CONFIG"
  echo "database: $DB"
  if [ -f "$CONFIG" ]; then
    configured_repo=$(sed -n 's/.*"url"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' \
      "$CONFIG" | head -n 1)
    echo "configured repo: ${configured_repo:-<none>}"
  else
    echo "configured repo: <config missing>"
  fi
  echo "default repo: $DEFAULT_REPO_URL"
}

bip_clean() {
  # Remove downloaded .bpkg cache (installed packages unaffected).
  local n=0
  if [ -d "$CACHE" ]; then
    n=$(ls -1 "$CACHE" 2>/dev/null | wc -l | tr -d ' ')
    rm -f "$CACHE"/*.bpkg
  fi
  echo "cache cleaned ($n files)"
}

bip_help() {
  cat <<'EOF'
usage: bpm <command> [args]

commands:
  help
  version
  list
  update
  search <term>
  info <package>
  install <package>
  remove <package>
  upgrade <package>
  clean
  repo add <name> <url>
  repo remove <name>
  repo list
  verify
  doctor
EOF
}

cmd="${1:-}"
if [ -n "$cmd" ]; then
  shift || true
fi
bip_init

case "$cmd" in
  help|"") bip_help ;;
  version) echo "$BPM_NAME $BPM_VERSION" ;;
  list) bip_list ;;
  update) bip_update "${1:-}" ;;
  search) bip_search "${1:-}" ;;
  info) bip_info "${1:-}" ;;
  install) bip_install "${1:-}" ;;
  remove) bip_remove "${1:-}" ;;
  upgrade) bip_upgrade "${1:-}" ;;
  clean) bip_clean ;;
  verify) bip_verify ;;
  doctor) bip_doctor ;;
  repo)
    sub="${1:-}"
    shift || true
    case "$sub" in
      add) bip_repo_add "${1:-}" "${2:-}" ;;
      remove) bip_repo_remove "${1:-}" ;;
      list) bip_repo_list ;;
      *) bip_help ;;
    esac
    ;;
  *) bip_help; exit 2 ;;
esac
