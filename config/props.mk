ifndef _DUMBOS_PROPS_MK_INCLUDED
_DUMBOS_PROPS_MK_INCLUDED := true

# ==============================================================================
# DumbOS Performance, GPU Responsiveness & Lean Runtime Properties
# All assignments use `?=` so device-specific props always win cleanly without
# duplicate-sysprop build errors (post_process_props.py).
# Full GPU RenderThread acceleration is kept enabled for crisp 60/120fps OLED UI,
# while heavy background blurs and background tracing remain disabled.
# ==============================================================================

PRODUCT_SYSTEM_PROPERTIES += \
    dalvik.vm.systemuicompilerfilter?=speed \
    pm.dexopt.install?=speed-profile \
    pm.dexopt.bg-dexopt?=speed-profile

PRODUCT_PRODUCT_PROPERTIES += \
    persist.traced.enable?=0 \
    ro.setupwizard.mode?=DISABLED \
    ro.launcher.blur.appLaunch?=0 \
    ro.surface_flinger.supports_background_blur?=0 \
    ro.config.max_starting_bg?=4 \
    pm.dexopt.downgrade_after_inactive_days?=14

endif # _DUMBOS_PROPS_MK_INCLUDED
