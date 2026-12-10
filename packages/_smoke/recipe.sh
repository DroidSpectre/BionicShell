PKG_NAME=bionicshell-smoke
PKG_VERSION=1.0
PKG_REVISION=
PKG_ABI=bionic
PKG_LICENSE=MIT
PKG_LICENSE_FILE=share/licenses/bionicshell-smoke/LICENSE
PKG_MIN_API=26
PKG_MIN_GLIBC=0
PKG_INTERP=
PKG_RPATH=
PKG_NEEDED=
PKG_DEPENDS=
PKG_PROVIDES=bionicshell-smoke
PKG_CONFLICTS=
PKG_SOURCE_URL=
PKG_SOURCE_SHA256=

stage() {
    mkdir -p "$STAGE/bin" "$STAGE/share/licenses/$PKG_NAME"
    printf '#!/bin/sh\necho "BionicShell package smoke test"\n' > "$STAGE/bin/bionicshell-smoke"
    chmod 755 "$STAGE/bin/bionicshell-smoke"
    printf 'MIT License\n\nPermission is hereby granted, free of charge, to any person obtaining a copy\nof this software and associated documentation files (the "Software"), to deal\nin the Software without restriction.\n' > "$STAGE/share/licenses/$PKG_NAME/LICENSE"
}
