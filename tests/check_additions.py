#!/usr/bin/env python3
"""Source/packaging assertions; does NOT establish runtime feature compatibility."""
import re
import subprocess
from pathlib import Path
from xml.etree import ElementTree as ET
root=Path(__file__).resolve().parent.parent
app=root/'app/src/main'
pkg=app/'java/com/fold8/secondsclock'
manifest=ET.parse(app/'AndroidManifest.xml').getroot()
ns='{http://schemas.android.com/apk/res/android}'
gradle=(root/'app/build.gradle').read_text()
assert "namespace 'com.fold8.secondsclock'" in gradle
assert "applicationId 'com.fold8.secondsclock'" in gradle
assert {permission.attrib[ns + 'name'] for permission in manifest.findall('uses-permission')} == {
    'android.permission.ACCESS_NETWORK_STATE',
    'android.permission.INTERNET',
}
application = manifest.find('application')
activities = application.findall('activity')
assert any(x.attrib.get(ns+'name')=='com.fold8.secondsclock.LabHubActivity' and
           x.attrib.get(ns+'exported')=='false' for x in activities)
assert any(activity.attrib[ns + 'name'].endswith('.ControlLabActivity') for activity in activities)
clock_settings = next(activity for activity in activities
                      if activity.attrib[ns + 'name'].endswith('.ClockSecondsActivity'))
assert clock_settings.attrib[ns + 'exported'] == 'true'
settings_categories = {category.attrib[ns + 'name'] for category in clock_settings.findall('intent-filter/category')}
assert settings_categories == {'android.intent.category.INFO', 'de.robv.android.xposed.category.MODULE_SETTINGS'}
tile = next(service for service in application.findall('service')
            if service.attrib[ns + 'name'].endswith('.ClockSecondsTile'))
assert tile.attrib[ns + 'exported'] == 'true'
assert tile.attrib[ns + 'permission'] == 'android.permission.BIND_QUICK_SETTINGS_TILE'
assert any(action.attrib.get(ns + 'name') == 'android.service.quicksettings.action.QS_TILE'
           for action in tile.findall('intent-filter/action'))
launcher = next(alias for alias in application.findall('activity-alias')
                if alias.attrib[ns + 'name'].endswith('.Launcher'))
assert launcher.attrib[ns + 'targetActivity'] == clock_settings.attrib[ns + 'name']
assert any(category.attrib.get(ns + 'name') == 'android.intent.category.LAUNCHER'
           for category in launcher.findall('intent-filter/category'))
assert (app/'assets/xposed_init').read_text().strip()=='com.fold8.secondsclock.SecondsHook'
subprocess.run(['sha256sum','-c','tests/clock-core.sha256'],cwd=root,check=True,stdout=subprocess.DEVNULL)
ui=(pkg/'ControlLabActivity.java').read_text()
hub=(pkg/'LabHubActivity.java').read_text()
diag=(pkg/'LabDiagnostics.java').read_text()
json=(pkg/'LabData.java').read_text()
style=(pkg/'LabUiPrefs.java').read_text()
assert all(x in ui for x in ['LabHubActivity.class','extraUi.stickyPreview','extraUi.oledBlack','extraUi.compact','extraUi.cardOpacity','extraUi.textScale','onActivityResult'])
assert all(x in hub for x in ['ClockConfig.loadRemote','LabData.parseClock','LabUiPrefs.parse','startActivity','ProcessBuilder("su"','waitFor(9, TimeUnit.SECONDS)',
    'Battery', 'restore', 'rootTaskId', 'Settings.ACTION_APPLICATION_DETAILS_SETTINGS'])
assert all(x in json for x in ['JSONObject','inRange','clockJson','parseClock','parseAppearance','commit()'])
assert 'getSharedPreferences(FILE,Context.MODE_PRIVATE)' in style
assert 'android.os.BatteryManager' in diag
assert 'PowerManager' in diag and 'NetworkCapabilities' in diag
assert diag.count('add(out,')>=35,diag.count('add(out,')
assert hub.count('button(')-1>=50,hub.count('button(')
assert hub.count('toggle(')-1>=5
assert hub.count('inputNumber(')-1>=4
catalog=(root/'FEATURES.md').read_text()
items=re.findall(r'^\d+\. ',catalog,re.M)
assert len(items)>=50,len(items)
assert all(x in ui for x in ['shadeSeconds','doubleTapShade','gestureHaptic','showAmPm'])
assert all(x in json for x in ['shadeSeconds','doubleTapShade','gestureHaptic','showAmPm'])
print('PASS: v19 keeps the existing Control Center and adds protected Quick Settings and module settings entry points.')
print('Action buttons:',hub.count('button(')-1,'new switches:',hub.count('toggle(')-1,
      'numeric controls:',hub.count('inputNumber(')-1,'readings:',diag.count('add(out,'),'catalog entries:',len(items))
