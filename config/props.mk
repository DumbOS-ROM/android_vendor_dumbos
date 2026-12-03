ifndef _DUMBOS_PROPS_MK_INCLUDED
_DUMBOS_PROPS_MK_INCLUDED := true

# ==============================================================================
# DumbOS Performance, GPU Responsiveness & Lean Runtime Properties
# All assignments use `?=` so device-specific props always win cleanly without
# duplicate-sysprop build errors (post_process_props.py).
# Full GPU RenderThread acceleration is kept enabled for crisp 60/120fps UI,
# Android Go devices (e.g. serrano3gxx) retain their own device-tree low_ram
# props, and zero essential features are removed.
# ==============================================================================

PRODUCT_SYSTEM_PROPERTIES += \
    dalvik.vm.systemuicompilerfilter?=speed \
    pm.dexopt.install?=speed-profile \
    pm.dexopt.bg-dexopt?=speed-profile \
    pm.dexopt.shared?=speed

PRODUCT_PRODUCT_PROPERTIES += \
    persist.traced.enable?=0 \
    ro.setupwizard.mode?=DISABLED \
    ro.launcher.blur.appLaunch?=0 \
    ro.surface_flinger.supports_background_blur?=0 \
    ro.config.max_starting_bg?=4 \
    pm.dexopt.downgrade_after_inactive_days?=14 \
    dalvik.vm.minidebuginfo?=false \
    dalvik.vm.dex2oat-minidebuginfo?=false \
    dalvik.vm.checkjni?=false \
    debug.hwui.skia_tracing_enabled?=false \
    debug.hwui.skia_use_perfetto_track_events?=false \
    debug.renderengine.skia_use_perfetto_track_events?=false \
    persist.logd.size?=65536 \
    persist.sys.lmk.reportkills?=false

endif # _DUMBOS_PROPS_MK_INCLUDED
