PKG_NAME=ca-certificates
PKG_VERSION=2026-11-05
PKG_REVISION=1
PKG_ABI=bionic
PKG_LICENSE=MPL-2.0
PKG_LICENSE_FILE=share/licenses/ca-certificates/MPL-2.0.txt
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED=
PKG_DEPENDS=
PKG_PROVIDES=ca-certificates
PKG_CONFLICTS=
PKG_SOURCE_URL=https://curl.se/ca/cacert-2026-11-05.pem
PKG_SOURCE_SHA256=427c064216761a1e72a8b30f0d954d08cb6e4435a82091fb865afd20c8497285

stage() {
    source_file="$WORK/cacert.pem"
    if [ ! -f "$source_file" ]; then
        curl -fsSL --retry 3 --max-time 60 "$PKG_SOURCE_URL" -o "$source_file"
    fi
    printf '%s  %s\n' "$PKG_SOURCE_SHA256" "$source_file" | sha256sum -c -
    mkdir -p "$STAGE/etc/ssl/certs" "$STAGE/share/licenses/$PKG_NAME"
    cp "$source_file" "$STAGE/etc/ssl/certs/ca-certificates.crt"
    ln -sf certs/ca-certificates.crt "$STAGE/etc/ssl/cert.pem"
    cp "$RECIPE_DIR/MPL-2.0.txt" "$STAGE/share/licenses/$PKG_NAME/MPL-2.0.txt"
}
