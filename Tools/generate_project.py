#!/usr/bin/env python3
"""Generate a dependency-free Xcode project for the native iPad/Catalyst app + Vehicle Widget."""
import pathlib, hashlib, json, os, plistlib, subprocess
root = pathlib.Path(__file__).resolve().parents[1]
project = root / 'TDSCarKit.xcodeproj'; project.mkdir(exist_ok=True)
# Keep local signing choices when regenerating an existing project.
local_settings = {}
existing = project / 'project.pbxproj'
if existing.exists():
    try:
        converted = subprocess.run(['plutil', '-convert', 'xml1', '-o', '-', str(existing)],
                                   check=True, capture_output=True)
        previous = plistlib.loads(converted.stdout)['objects']
        for item in previous.values():
            if item.get('isa') == 'PBXNativeTarget' and item.get('name') == 'TDSCarKit':
                configs = previous[item['buildConfigurationList']]['buildConfigurations']
                local_settings = {previous[key]['name']: previous[key]['buildSettings'] for key in configs}
                break
    except Exception:
        pass
def uid(name): return hashlib.sha1(name.encode()).hexdigest()[:24].upper()
def q(value): return json.dumps(str(value))
objects = []
def add(key, value): objects.append(f'{uid(key)} = {{ {value} }};'); return uid(key)

def filetype(path):
    return {'.c':'sourcecode.c.c', '.m':'sourcecode.c.objc', '.swift':'sourcecode.swift',
            '.plist':'text.plist.xml', '.entitlements':'text.plist.entitlements'}[path.suffix]

# ---------- App target sources ----------
app_sources = sorted([*root.glob('App/*.swift'), *root.glob('App/*.m'), *root.glob('App/*.c'),
                      *(root / 'Sources/TDSCarKitCore').rglob('*.swift'), *root.glob('Sources/CTDSCarKitCrypto/*.c')])
app_refs = []; app_builds = []
for path in app_sources:
    relative = str(path.relative_to(root))
    ref = add('ref:'+relative, f'isa = PBXFileReference; lastKnownFileType = {filetype(path)}; path = {q(relative)}; sourceTree = "<group>";')
    app_refs.append(ref)
    app_builds.append(add('build:'+relative, f'isa = PBXBuildFile; fileRef = {ref};'))

# ---------- Widget target sources ----------
# Widget 复用数据层 / 场景层（只读 App Group），避免重复实现。
widget_sources = sorted([*root.glob('Widget/*.swift'), root/'App/CfMotoApi.swift', root/'App/SceneComposer.swift'])
widget_refs = []; widget_builds = []
for path in widget_sources:
    relative = str(path.relative_to(root))
    ref = add('wref:'+relative, f'isa = PBXFileReference; lastKnownFileType = {filetype(path)}; path = {q(relative)}; sourceTree = "<group>";')
    widget_refs.append(ref)
    widget_builds.append(add('wbuild:'+relative, f'isa = PBXBuildFile; fileRef = {ref};'))

# ---------- Resources (App) ----------
all_refs = list(app_refs) + list(widget_refs)
assets = add('assets', 'isa = PBXFileReference; lastKnownFileType = folder.assetcatalog; path = App/Assets.xcassets; sourceTree = "<group>";')
all_refs.append(assets)
resource_builds = [add('assets-build', f'isa = PBXBuildFile; fileRef = {assets};')]
localization_path = 'App/Localization/Localizable.xcstrings'
localization_ref = add('ref:'+localization_path, f'isa = PBXFileReference; lastKnownFileType = text.json.xcstrings; path = {q(localization_path)}; sourceTree = "<group>";')
all_refs.append(localization_ref)
resource_builds.append(add('build:'+localization_path, f'isa = PBXBuildFile; fileRef = {localization_ref};'))
privacy_children = []
for language in ['en', 'zh-Hans']:
    path = f'App/Localization/{language}.lproj/InfoPlist.strings'
    privacy_children.append(add('ref:'+path, f'isa = PBXFileReference; lastKnownFileType = text.plist.strings; name = {q(language)}; path = {q(path)}; sourceTree = "<group>";'))
privacy_group = add('privacy-localizations', f'isa = PBXVariantGroup; children = ({",".join(privacy_children)},); name = InfoPlist.strings; sourceTree = "<group>";')
all_refs.append(privacy_group)
resource_builds.append(add('privacy-build', f'isa = PBXBuildFile; fileRef = {privacy_group};'))
for license_path in ['App/KCP-LICENSE.txt', 'App/ANTBMS-LICENSE.txt', 'App/YANYANG-BMS-LICENSE.txt', 'App/MOTO-HUB-LICENSE.txt', 'App/maibms-MIT.txt']:
    license_ref = add('ref:'+license_path, f'isa = PBXFileReference; lastKnownFileType = text; path = {q(license_path)}; sourceTree = "<group>";')
    all_refs.append(license_ref)
    resource_builds.append(add('build:'+license_path, f'isa = PBXBuildFile; fileRef = {license_ref};'))
receiver_path = 'App/Localization/Receiver.en.html'
receiver_ref = add('ref:'+receiver_path, f'isa = PBXFileReference; lastKnownFileType = text.html; path = {q(receiver_path)}; sourceTree = "<group>";')
all_refs.append(receiver_ref)
resource_builds.append(add('build:'+receiver_path, f'isa = PBXBuildFile; fileRef = {receiver_ref};'))
for path in sorted(root.glob('App/Support/*')):
    relative = str(path.relative_to(root))
    ft = 'text.json' if path.suffix == '.json' else 'image.png'
    ref = add('ref:'+relative, f'isa = PBXFileReference; lastKnownFileType = {ft}; path = {q(relative)}; sourceTree = "<group>";')
    all_refs.append(ref)
    resource_builds.append(add('build:'+relative, f'isa = PBXBuildFile; fileRef = {ref};'))
for path in sorted(root.glob('App/BundledIdentity/*')):
    relative = str(path.relative_to(root))
    ref = add('ref:'+relative, f'isa = PBXFileReference; lastKnownFileType = file; path = {q(relative)}; sourceTree = "<group>";')
    all_refs.append(ref)
    resource_builds.append(add('build:'+relative, f'isa = PBXBuildFile; fileRef = {ref};'))

# ---------- Products ----------
product = add('product', 'isa = PBXFileReference; explicitFileType = wrapper.application; path = TDSCarKit.app; sourceTree = BUILT_PRODUCTS_DIR;')
widget_product = add('widget-product', 'isa = PBXFileReference; explicitFileType = wrapper.app-extension; path = VehicleWidget.appex; sourceTree = BUILT_PRODUCTS_DIR;')
products = add('products', f'isa = PBXGroup; name = Products; children = ({product},{widget_product},); sourceTree = "<group>";')
# Entitlement file refs
app_ent_ref = add('ref-ent-app', 'isa = PBXFileReference; lastKnownFileType = text.plist.entitlements; path = "App/TDSCarKit.entitlements"; sourceTree = "<group>";')
widget_ent_ref = add('ref-ent-widget', 'isa = PBXFileReference; lastKnownFileType = text.plist.entitlements; path = "Widget/VehicleWidget.entitlements"; sourceTree = "<group>";')
widget_info_ref = add('ref-widget-info', 'isa = PBXFileReference; lastKnownFileType = text.plist.xml; path = "Widget/Info.plist"; sourceTree = "<group>";')
all_refs += [app_ent_ref, widget_ent_ref, widget_info_ref]
add('group', f'isa = PBXGroup; children = ({",".join(all_refs + [products])},); sourceTree = "<group>";')

# ---------- Build phases ----------
add('sources', f'isa = PBXSourcesBuildPhase; buildActionMask = 2147483647; files = ({",".join(app_builds)},); runOnlyForDeploymentPostprocessing = 0;')
add('resources', f'isa = PBXResourcesBuildPhase; buildActionMask = 2147483647; files = ({",".join(resource_builds)},); runOnlyForDeploymentPostprocessing = 0;')
add('frameworks', 'isa = PBXFrameworksBuildPhase; buildActionMask = 2147483647; files = (); runOnlyForDeploymentPostprocessing = 0;')
# Widget phases (no asset resources; SwiftUI provided by system)
add('widget-sources', f'isa = PBXSourcesBuildPhase; buildActionMask = 2147483647; files = ({",".join(widget_builds)},); runOnlyForDeploymentPostprocessing = 0;')
add('widget-frameworks', 'isa = PBXFrameworksBuildPhase; buildActionMask = 2147483647; files = (); runOnlyForDeploymentPostprocessing = 0;')
add('widget-resources', 'isa = PBXResourcesBuildPhase; buildActionMask = 2147483647; files = (); runOnlyForDeploymentPostprocessing = 0;')
# Embed App Extensions phase (App target)
embed_build = add('embed-widget-build', f'isa = PBXBuildFile; fileRef = {widget_product}; settings = {{ ATTRIBUTES = (RemoveHeadersOnCopy, ); }};')
add('embed-extensions', f'isa = PBXCopyFilesBuildPhase; dstPath = ""; dstSubfolderSpec = 13; buildActionMask = 2147483647; files = ({embed_build},); runOnlyForDeploymentPostprocessing = 0;')
# Target dependency
widget_target_dep = add('widget-target-dep', f'isa = PBXTargetDependency; target = {uid("widget-target")}; targetProxy = {uid("widget-target-proxy")};')
container_proxy = add('project-proxy', 'isa = PBXContainerItemProxy; containerPortal = '+uid('project')+'; proxyType = 1; remoteGlobalIDString = '+uid('widget-target')+'; remoteInfo = VehicleWidget;')
widget_proxy = add('widget-target-proxy', 'isa = PBXContainerItemProxy; containerPortal = '+uid('project')+'; proxyType = 1; remoteGlobalIDString = '+uid('widget-target')+'; remoteInfo = VehicleWidget;')

# ---------- Build settings ----------
common = {
'PRODUCT_NAME':'TDSCarKit', 'PRODUCT_BUNDLE_IDENTIFIER':'local.tds.carkit', 'SWIFT_VERSION':'5.0',
'IPHONEOS_DEPLOYMENT_TARGET':'16.0', 'MACOSX_DEPLOYMENT_TARGET':'13.3', 'TARGETED_DEVICE_FAMILY':'1,2',
'SDKROOT':'iphoneos','SUPPORTED_PLATFORMS':'iphoneos iphonesimulator macosx', 'SUPPORTS_MACCATALYST':'YES',
'SUPPORTS_MAC_DESIGNED_FOR_IPHONE_IPAD':'YES', 'DERIVE_MACCATALYST_PRODUCT_BUNDLE_IDENTIFIER':'NO',
'INFOPLIST_FILE':'App/Info.plist', 'GENERATE_INFOPLIST_FILE':'NO', 'ASSETCATALOG_COMPILER_APPICON_NAME':'AppIcon', 'CODE_SIGN_STYLE':'Automatic', 'CODE_SIGN_ENTITLEMENTS':'$(TDS_WIFI_ENTITLEMENTS)', 'TDS_WIFI_NAME_DETECTION':'NO',
'SWIFT_OBJC_BRIDGING_HEADER':'App/TDSCarKit-Bridging-Header.h',
'HEADER_SEARCH_PATHS':'$(SRCROOT)/Sources/CTDSCarKitCrypto/include', 'CLANG_ENABLE_MODULES':'YES',
'CLANG_ENABLE_OBJC_ARC':'YES',
'ENABLE_DEBUG_DYLIB':'NO', 'ENABLE_USER_SCRIPT_SANDBOXING':'YES', 'ENABLE_APP_SANDBOX':'NO',
'LD_RUNPATH_SEARCH_PATHS':'$(inherited) @executable_path/Frameworks',
}
# Widget bundle id 必须以主 App bundle id 为前缀（iOS 嵌入校验）。
widget_bundle = os.environ.get('TDS_BUNDLE_IDENTIFIER', 'local.tds.carkit') + '.VehicleWidget'
widget_common = {
'PRODUCT_NAME':'VehicleWidget', 'PRODUCT_BUNDLE_IDENTIFIER':widget_bundle, 'SWIFT_VERSION':'5.0',
'IPHONEOS_DEPLOYMENT_TARGET':'16.0', 'TARGETED_DEVICE_FAMILY':'1,2',
'SDKROOT':'iphoneos','SUPPORTED_PLATFORMS':'iphoneos iphonesimulator',
'INFOPLIST_FILE':'Widget/Info.plist', 'GENERATE_INFOPLIST_FILE':'NO',
'CODE_SIGN_STYLE':'Automatic', 'CODE_SIGN_ENTITLEMENTS':'Widget/VehicleWidget.entitlements',
'CLANG_ENABLE_MODULES':'YES', 'CLANG_ENABLE_OBJC_ARC':'YES',
'ENABLE_USER_SCRIPT_SANDBOXING':'YES', 'SKILL_INSTALLED':'NO',
'LD_RUNPATH_SEARCH_PATHS':'$(inherited) @executable_path/Frameworks @executable_path/../../Frameworks',
}
for scope in ['project','target','widget']:
    configs=[]
    for name in ['Debug','Release']:
        if scope=='widget':
            settings = dict(widget_common)
        elif scope=='target':
            settings = dict(common)
            for key, environment in [('PRODUCT_BUNDLE_IDENTIFIER', 'TDS_BUNDLE_IDENTIFIER'),
                                     ('DEVELOPMENT_TEAM', 'TDS_DEVELOPMENT_TEAM')]:
                value = os.environ.get(environment, local_settings.get(name, {}).get(key, settings.get(key)))
                if value is not None: settings[key] = value
            settings.update({'SWIFT_OPTIMIZATION_LEVEL':'-O','DEBUG_INFORMATION_FORMAT':'dwarf','SWIFT_ACTIVE_COMPILATION_CONDITIONS':'DEBUG' if name=='Debug' else ''})
            # App Group entitlement for main app (fixed, independent of Wi-Fi entitlement env)
            settings['CODE_SIGN_ENTITLEMENTS'] = 'App/TDSCarKit.entitlements'
        else:
            settings = {'CLANG_ENABLE_MODULES':'YES'}
        configs.append(add(scope+name, 'isa = XCBuildConfiguration; name = '+name+'; buildSettings = {'+' '.join(f'{k} = {q(v)};' for k,v in settings.items())+'};'))
    add(scope+'configs', f'isa = XCConfigurationList; buildConfigurations = ({",".join(configs)},); defaultConfigurationIsVisible = 0; defaultConfigurationName = Release;')

# ---------- Targets ----------
add('target', f'isa = PBXNativeTarget; name = TDSCarKit; productName = TDSCarKit; productReference = {product}; productType = "com.apple.product-type.application"; buildConfigurationList = {uid("targetconfigs")}; buildPhases = ({uid("sources")},{uid("frameworks")},{uid("resources")},{uid("embed-extensions")},); buildRules = (); dependencies = ({widget_target_dep},);')
add('widget-target', f'isa = PBXNativeTarget; name = VehicleWidget; productName = VehicleWidget; productReference = {widget_product}; productType = "com.apple.product-type.app-extension"; buildConfigurationList = {uid("widgetconfigs")}; buildPhases = ({uid("widget-sources")},{uid("widget-frameworks")},{uid("widget-resources")},); buildRules = (); dependencies = ();')
add('project', f'isa = PBXProject; attributes = {{ LastUpgradeCheck = 1600; TargetAttributes = {{ {uid("target")} = {{ CreatedOnToolsVersion = 16.0; }}; {uid("widget-target")} = {{ CreatedOnToolsVersion = 16.0; }}; }}; }}; buildConfigurationList = {uid("projectconfigs")}; compatibilityVersion = "Xcode 14.0"; developmentRegion = "zh-Hans"; knownRegions = ("zh-Hans", en, Base); mainGroup = {uid("group")}; productRefGroup = {products}; projectDirPath = ""; projectRoot = ""; targets = ({uid("target")},{uid("widget-target")},);')
(project/'project.pbxproj').write_text('// !$*UTF8*$!\n{ archiveVersion = 1; classes = {}; objectVersion = 56; objects = {\n'+'\n'.join(objects)+f'\n}}; rootObject = {uid("project")}; }}\n')

# ---------- Schemes ----------
schemes=project/'xcshareddata/xcschemes';schemes.mkdir(parents=True,exist_ok=True)
def reference_for(target_uid, name):
    return f'<BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="{target_uid}" BuildableName="{name}" BlueprintName="{name.split(".")[0]}" ReferencedContainer="container:TDSCarKit.xcodeproj"/>'
app_ref = reference_for(uid('target'), 'TDSCarKit.app')
(schemes/'TDSCarKit.xcscheme').write_text(f'''<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.3">
<BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries><BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES">{app_ref}</BuildActionEntry><BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES">{reference_for(uid('widget-target'),'VehicleWidget.appex')}</BuildActionEntry></BuildActionEntries></BuildAction>
<LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.IDEFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" allowLocationSimulation="YES"><BuildableProductRunnable runnableDebuggingMode="0">{app_ref}</BuildableProductRunnable></LaunchAction>
<ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES"><BuildableProductRunnable runnableDebuggingMode="0">{app_ref}</BuildableProductRunnable></ProfileAction>
<AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>''')
print(project)
