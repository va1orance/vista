#!/bin/bash
set -eu
ssh orbit-phone 'orbit-shell -c "settings put global force_fsg_nav_bar 0; sleep 1; settings get global force_fsg_nav_bar; settings get secure navigation_mode"'
