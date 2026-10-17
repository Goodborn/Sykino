#!/bin/sh
# Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
# SPDX-License-Identifier: GPL-3.0-or-later

# libmpv needs C number formatting, set before the app starts
export LC_NUMERIC=C
exec /opt/sykino/bin/sykino "$@"
