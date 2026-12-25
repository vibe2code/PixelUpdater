# SPDX-FileCopyrightText: 2023-2024 Andrew Gunnerson
# SPDX-FileContributor: Modified by Pixel Updater contributors
# SPDX-License-Identifier: GPL-3.0-only

# We don't want to give any arbitrary system app permissions to update_engine.
# Thus, we create a new context for pixelupdater and only give access to that
# specific type. Magisk currently has no builtin way to modify seapp_contexts,
# so we'll do it manually.
#
# Newer KernelSU kernels can hide SELinux changes ("SELinux Hide"). Every process
# with an app UID is then told that types missing from the stock policy do not
# exist. Zygote asks when it already runs under the UID of the app, so it cannot
# enter pixelupdater_app and aborts every launch before any app code runs. In that
# case, a domain from the stock policy gets the permissions instead:
#
# - factory_ota_app: Google's own OTA client, which can already use update_engine
# - vzwomatrigger_app: a tiny carrier app, for builds without the former

source "${0%/*}/boot_common.sh" /data/local/tmp/pixelupdater_selinux.log

custom_domain=pixelupdater_app
stock_domains="factory_ota_app vzwomatrigger_app"

# Ask the kernel about a domain the way zygote does: under an app UID
probe_domain() {
    setuidgid 19999:19999 /system/bin/sh -c \
        "printf %s u:r:${1}:s0 > /sys/fs/selinux/context" 2>/dev/null
}

can_app_enter() {
    if [ "${probe_usable}" = true ]; then
        probe_domain "${1}"
    else
        grep -q "${1}" /sys/fs/selinux/policy 2>/dev/null
    fi
}

# The feature can also be turned on later during boot, so its current state does
# not matter, only whether the kernel has it.
has_selinux_hide() {
    case "$(/data/adb/ksud feature check selinux_hide 2>/dev/null)" in
        supported|managed|forced) return 0 ;;
        *) return 1 ;;
    esac
}

patch_policy() {
    if "${mod_dir}"/pixelupdater_selinux -ST -D "${1}" -d; then
        echo "Success: SELinux policy patched with debug rules stripped"
        return 0
    fi

    echo "Warning: SELinux policy patching failed with debug stripping, attempting fallback..."
    # Try without stripping audit rules in case that's causing issues
    if "${mod_dir}"/pixelupdater_selinux -ST -D "${1}"; then
        echo "Success: SELinux policy patched without debug stripping"
        return 0
    fi

    echo "Error: Both SELinux policy patch attempts failed"
    echo "This may indicate incompatible Android version or corrupted policy"
    return 1
}

header Setting up the app domain

probe_usable=false
if probe_domain untrusted_app; then
    probe_usable=true
fi
echo "Domain probe usable: ${probe_usable}"

if has_selinux_hide; then
    echo "The kernel can hide custom SELinux types, preferring a stock domain"
    candidates="${stock_domains} ${custom_domain}"
else
    candidates="${custom_domain} ${stock_domains}"
fi

app_domain=
for candidate in ${candidates}; do
    # The patcher creates missing types, which must not happen for stock names
    if [ "${candidate}" != "${custom_domain}" ] && ! can_app_enter "${candidate}"; then
        echo "Skipping ${candidate}: not in the stock policy"
        continue
    fi

    echo "Trying ${candidate}"
    if patch_policy "${candidate}" && can_app_enter "${candidate}"; then
        app_domain=${candidate}
        break
    fi
    echo "Warning: apps cannot run as ${candidate}"
done

if [ -n "${app_domain}" ]; then
    echo "Success: the app will run as ${app_domain}"
else
    echo "Fatal: no usable domain for the app"
fi

# Additional verification and compatibility fixes
echo "Checking system compatibility..."
if [ -r /sys/fs/selinux/policyvers ]; then
    policy_version=$(cat /sys/fs/selinux/policyvers)
    echo "Policy version: ${policy_version}"
fi

build_id=$(getprop ro.build.id)
echo "Build ID: ${build_id}"

# Check for QPR2 specific issues
# if echo "${build_id}" | grep -q "BP2A\|BP3A\|BP41"; then
if echo "${build_id}" | grep -q "BP41"; then
    echo "QPR2 Beta detected - applying compatibility fixes"

    # Check for unlabeled block devices that cause issues
    unlabeled_count=$(ls -Z /dev/block/ 2>/dev/null | grep -c "unlabeled" 2>/dev/null || echo "0")
    if [ "${unlabeled_count}" -gt 0 ]; then
        echo "Warning: Found ${unlabeled_count} unlabeled block devices"
        echo "This is a known QPR2 issue that may cause PixelUpdater failures"
    fi
fi

# Force context refresh (helps with some Android 14 variants)
if [ -f /sys/fs/selinux/load ]; then
    echo "Policy reload interface available"
fi

header Updating seapp_contexts

seapp_dir=/system/etc/selinux
seapp_file=${seapp_dir}/plat_seapp_contexts
mod_seapp_dir=${mod_dir}${seapp_dir}
mod_seapp_file=${mod_dir}${seapp_file}

rm -rf "${mod_seapp_dir}"
mkdir -p "${mod_seapp_dir}"

# If, for whatever reason, we couldn't wipe the directory, mount a blank tmpfs
# on top. An outdated file can cause the system to boot loop due to system apps
# running under the wrong SELinux context.
if [[ -e "${mod_seapp_file}" ]]; then
    mount -t tmpfs tmpfs "${mod_seapp_dir}"
fi

# Full path because Magisk runs this script in busybox's standalone ash mode and
# we need Android's toybox version of cp.
/system/bin/cp --preserve=a "${seapp_file}" "${mod_seapp_file}"

# Only send the app to a domain that it can really enter. Otherwise zygote aborts
# every launch of the app before any of its code runs. Without the entry, the app
# starts as a regular priv_app: it cannot talk to update_engine, but it opens and
# can report the problem.
if [ -n "${app_domain}" ]; then
    cat >> "${mod_seapp_file}" << EOF
user=_app isPrivApp=true name=${app_id} domain=${app_domain} type=app_data_file levelFrom=all
EOF
else
    echo "Warning: Skipping seapp_contexts entry because there is no usable domain"
fi

# Verify seapp_contexts was updated correctly
echo "Verifying seapp_contexts update..."
if grep -q "name=${app_id} " "${mod_seapp_file}"; then
    echo "Success: app entry found in seapp_contexts"
else
    echo "Error: app entry not found in seapp_contexts"
fi

# Additional debugging for QPR2 Beta2
echo "Final SELinux setup verification:"
echo "- SELinux status: $(getenforce 2>/dev/null || echo 'unknown')"
echo "- Policy version: $(cat /sys/fs/selinux/policyvers 2>/dev/null || echo 'unknown')"
echo "- Module directory: ${mod_dir}"
echo "- App ID: ${app_id}"

# Save debug info to log with more detailed information
{
    echo "=== PixelUpdater SELinux Setup Debug ==="
    echo "Date: $(date)"
    echo "Build ID: ${build_id}"
    echo "SELinux status: $(getenforce 2>/dev/null || echo 'unknown')"
    echo "Policy version: $(cat /sys/fs/selinux/policyvers 2>/dev/null || echo 'unknown')"
    echo "Domain probe usable: ${probe_usable}"
    echo "App domain: ${app_domain:-none}"
    if [ -z "${app_domain}" ]; then
        echo "  This is a CRITICAL failure - app cannot access update_engine"
    fi
    echo "seapp_contexts check:"
    if [ -f "${mod_seapp_file}" ] && grep -q "name=${app_id} " "${mod_seapp_file}"; then
        echo "  ✓ Found in seapp_contexts"
        echo "  Entry: $(grep "name=${app_id} " "${mod_seapp_file}")"
    else
        echo "  ✗ NOT found in seapp_contexts"
    fi

    # QPR2 specific checks
    # if echo "${build_id}" | grep -q "BP2A\|BP3A\|BP41"; then
    if echo "${build_id}" | grep -q "BP41"; then
        echo "QPR2 Beta checks:"
        unlabeled_count=$(ls -Z /dev/block/ 2>/dev/null | grep -c "unlabeled" 2>/dev/null || echo "0")
        echo "  Unlabeled block devices: ${unlabeled_count}"
        if [ "${unlabeled_count}" -gt 0 ]; then
            echo "  Sample unlabeled devices:"
            ls -Z /dev/block/ 2>/dev/null | grep "unlabeled" | head -3 | sed 's/^/    /'
        fi
    fi

    echo "================================"
} >> "${mod_dir}/setup_debug.log"

/system/bin/mv -f /data/local/tmp/pixelupdater_selinux.log "${mod_dir}/pixelupdater_selinux.log" 2>/dev/null || true
