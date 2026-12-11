# Names are kept so crash logs and DebugLog stay readable. Shrinking and optimizing still run.
-dontobfuscate
# R8 with the default optimize rules plus library consumer rules reported no missing classes
# (checked against the R8 output of assembleRelease), so no -dontwarn lines are needed.
# Persisted enum names (VodPrefs fromName) use name, which is untouched without obfuscation.
