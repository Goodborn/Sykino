# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# Sourced by the packaging scripts. JB_BETA=1 makes Sykino Beta, its own app beside Sykino:
#   $beta     true/false, for Gradle's jb.beta
#   $id       sykino or sykino-beta (package, folders, commands)
#   $logo     the app icon (Sykino Beta has its own, with a BETA ribbon)
#   $product  Sykino or Sykino Beta (what people see)
#   edition <file>   prints a packaging file with Sykino Beta's names in it (comment lines and the
#                    GitHub address left alone); for Sykino, as it is
if [ "${JB_BETA:-0}" = 1 ]; then beta=true id=sykino-beta product="Sykino Beta"; else beta=false id=sykino product=Sykino; fi
logo=shared/src/commonMain/composeResources/drawable/logo.png; [ "$beta" = true ] && logo=shared/src/commonMain/composeResources/drawable/logo_beta.png
edition() {
  if [ "$beta" = true ]; then sed -e '/^[[:space:]]*#/b' -e 's/sykino/sykino-beta/g' -e 's/\([^/]\)Sykino/\1Sykino Beta/g' "$1"
  else cat "$1"; fi
}
