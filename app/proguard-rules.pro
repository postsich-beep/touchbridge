# Сервис спецвозможностей и приёмники объявлены в манифесте — R8 сохраняет их сам.
# Классы протокола не сериализуются рефлексией, дополнительных правил не нужно.
-dontwarn org.jetbrains.annotations.**

# Открытый исходный код — скрывать имена незачем, а текст сбоя (CrashText) с настоящими именами и номерами строк
# можно прислать снимком экрана и сразу понять, где упало.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Интервал связи Bluetooth LE сообщает система через метод, скрытый в SDK (есть с Android 8): в коде его никто
# не вызывает, поэтому без этих правил R8 его бы выбросил.
-keepclassmembers class * extends android.bluetooth.BluetoothGattCallback {
    public void onConnectionUpdated(android.bluetooth.BluetoothGatt, int, int, int, int);
}
-keepclassmembers class * extends android.bluetooth.BluetoothGattServerCallback {
    public void onConnectionUpdated(android.bluetooth.BluetoothDevice, int, int, int, int);
}
