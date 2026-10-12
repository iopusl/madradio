# Building MadRadio on Linux Mint - Complete Walkthrough

This guide will walk you through building the MadRadio app on your Linux Mint server using command-line tools (no GUI needed).

## Prerequisites Check

First, let's check what you have:

```bash
# Check Java version (need Java 17)
java -version

# Check if you have enough disk space (need ~5GB)
df -h

# Check RAM (need at least 4GB, 8GB recommended)
free -h
```

## Step 1: Install Java 17 (OpenJDK)

Android Studio/Gradle requires Java 17:

```bash
# Update package lists
sudo apt update

# Install OpenJDK 17
sudo apt install openjdk-17-jdk -y

# Verify installation
java -version
javac -version

# Set Java 17 as default (if you have multiple versions)
sudo update-alternatives --config java
sudo update-alternatives --config javac
```

Expected output: `openjdk version "17.x.x"`

## Step 2: Download Android Command Line Tools

```bash
# Create Android SDK directory
mkdir -p ~/android-sdk
cd ~/android-sdk

# Download Android command line tools (check for latest version at developer.android.com)
wget https://dl.google.com/android/repository/commandlinetools-linux-9477386_latest.zip

# Unzip
unzip commandlinetools-linux-9477386_latest.zip

# Create proper directory structure
mkdir -p cmdline-tools/latest
mv cmdline-tools/* cmdline-tools/latest/ 2>/dev/null || true
```

## Step 3: Set Up Environment Variables

Add these to your `~/.bashrc` or `~/.zshrc`:

```bash
# Open bashrc
nano ~/.bashrc

# Add these lines at the end:
export ANDROID_HOME=$HOME/android-sdk
export PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin
export PATH=$PATH:$ANDROID_HOME/platform-tools
export PATH=$PATH:$ANDROID_HOME/build-tools/34.0.0

# Save and exit (Ctrl+X, Y, Enter)

# Reload bashrc
source ~/.bashrc

# Verify
echo $ANDROID_HOME
```

## Step 4: Accept Licenses and Install SDK Components

```bash
# Accept all licenses
yes | sdkmanager --licenses

# Install required SDK components
sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"

# Verify installation
sdkmanager --list | grep installed
```

## Step 5: Copy the Project to Your Server

If you already downloaded the RadioStreamApp folder:

```bash
# Navigate to where you want to build
cd ~

# If the project is already on your server, great!
# If not, you can download it or copy from /mnt/user-data/outputs/

# For this example, let's copy from outputs:
cp -r /mnt/user-data/outputs/RadioStreamApp ~/
cd ~/RadioStreamApp
```

## Step 6: Make Gradle Wrapper Executable

```bash
# The gradle wrapper needs to be executable
chmod +x gradlew

# Verify
ls -la gradlew
```

## Step 7: Build the APK (Debug Version)

Now for the actual build:

```bash
# Clean any previous builds
./gradlew clean

# Build debug APK (first build will take 5-10 minutes as it downloads dependencies)
./gradlew assembleDebug

# If you see "BUILD SUCCESSFUL", you're done! 🎉
```

**What's happening:**
- Gradle downloads all dependencies (first time only)
- Compiles Kotlin code
- Packages resources
- Creates APK file

**Build output location:**
```
app/build/outputs/apk/debug/app-debug.apk
```

## Step 8: Find Your APK

```bash
# Locate the APK
ls -lh app/build/outputs/apk/debug/

# You should see: app-debug.apk
```

## Step 9: Transfer APK to Your Phone

### Option A: Using ADB (Android Debug Bridge)

```bash
# Install ADB if not already installed
sudo apt install adb -y

# Enable USB Debugging on your phone:
# Settings → About Phone → Tap "Build Number" 7 times
# Settings → Developer Options → Enable "USB Debugging"

# Connect phone via USB

# Check if device is connected
adb devices

# Install the APK
adb install app/build/outputs/apk/debug/app-debug.apk

# Done! App is now on your phone
```

### Option B: Using SCP/SFTP (If Phone Has SFTP Server)

```bash
# If you have an SFTP server app on your phone
scp app/build/outputs/apk/debug/app-debug.apk user@phone-ip:/sdcard/Download/
```

### Option C: HTTP Server (Easiest)

```bash
# Navigate to the APK directory
cd app/build/outputs/apk/debug/

# Start a simple HTTP server
python3 -m http.server 8080

# On your phone:
# 1. Find your server's IP: ip addr show
# 2. Open phone browser to: http://YOUR-SERVER-IP:8080
# 3. Download app-debug.apk
# 4. Install it

# Press Ctrl+C to stop server when done
```

### Option D: Transfer via Tailscale (Since You Use It)

```bash
# Your server IP on Tailscale (probably 100.x.x.x)
ip addr show tailscale0

# Start HTTP server as above
cd app/build/outputs/apk/debug/
python3 -m http.server 8080

# On phone (also connected to Tailscale):
# Browse to http://[tailscale-ip]:8080
# Download and install
```

## Troubleshooting Common Issues

### Issue: "Java version not found"
```bash
# Check Java installation
which java
java -version

# If wrong version, set Java 17
sudo update-alternatives --config java
```

### Issue: "SDK location not found"
```bash
# Verify ANDROID_HOME
echo $ANDROID_HOME

# Should output: /home/[your-user]/android-sdk

# If not, add to ~/.bashrc again and source it
```

### Issue: "Gradle build failed - Out of memory"
```bash
# Edit gradle.properties
nano gradle.properties

# Change this line:
org.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8

# Save and try building again
```

### Issue: "Could not resolve dependencies"
```bash
# Check internet connection
ping google.com

# Try clearing Gradle cache
rm -rf ~/.gradle/caches/

# Build again
./gradlew clean assembleDebug
```

### Issue: Build is taking forever
```bash
# This is normal for first build (5-10 minutes)
# Gradle is downloading dependencies

# You can watch progress:
./gradlew assembleDebug --info

# Or just wait patiently ☕
```

## Building a Release APK (Optional)

For a production-ready app with smaller size:

```bash
# Generate a keystore (one-time setup)
keytool -genkey -v -keystore ~/radio-app-key.keystore \
  -alias radio-key -keyalg RSA -keysize 2048 -validity 10000

# You'll be prompted for:
# - Keystore password (remember this!)
# - Your name, organization, etc.

# Create a file called keystore.properties in the root
nano keystore.properties

# Add these lines:
storePassword=YOUR_KEYSTORE_PASSWORD
keyPassword=YOUR_KEY_PASSWORD
keyAlias=radio-key
storeFile=/home/YOUR_USER/radio-app-key.keystore

# Save and exit

# Build release APK
./gradlew assembleRelease

# APK location:
# app/build/outputs/apk/release/app-release.apk
```

## Quick Command Reference

```bash
# Clean build
./gradlew clean

# Build debug APK
./gradlew assembleDebug

# Build release APK
./gradlew assembleRelease

# List all tasks
./gradlew tasks

# Check for dependency updates
./gradlew dependencyUpdates

# Run lint checks
./gradlew lint
```

## Verifying the APK

```bash
# Check APK info
aapt dump badging app/build/outputs/apk/debug/app-debug.apk | grep package

# Should show:
# package: name='com.radiostream' versionCode='1' versionName='1.0'

# Check APK size
ls -lh app/build/outputs/apk/debug/app-debug.apk

# Expected: ~10-20MB
```

## Final Steps on Your Phone

1. **Copy the APK** to your phone (use any method above)
2. **Locate the APK** in your Downloads folder
3. **Tap the APK** file
4. **Allow "Install from Unknown Sources"** if prompted
5. **Tap Install**
6. **Open the app**
7. **Add WEQX**: 
   - Name: `102.7 WEQX`
   - URL: `http://stream-01.surfernetwork.com:8000/WEQX`
8. **Hit Play!** 🎵

## Testing Android Auto

### Without a car (Desktop testing):

```bash
# Install Android Auto Desktop Head Unit
# Download from: https://github.com/martoreto/aauto-sdk

# Or test directly on phone:
# 1. Install Android Auto app from Play Store
# 2. Enable developer mode (tap version 10 times)
# 3. Enable "Unknown sources" in developer settings
# 4. Your app will appear!
```

## Automation Script (Optional)

Save this as `build-app.sh`:

```bash
#!/bin/bash
cd ~/RadioStreamApp
./gradlew clean
./gradlew assembleDebug

if [ $? -eq 0 ]; then
    echo "✅ BUILD SUCCESSFUL!"
    echo "APK location:"
    ls -lh app/build/outputs/apk/debug/app-debug.apk
    
    # Start HTTP server for easy download
    echo ""
    echo "Starting HTTP server on port 8080..."
    echo "Download from: http://$(hostname -I | awk '{print $1}'):8080"
    cd app/build/outputs/apk/debug/
    python3 -m http.server 8080
else
    echo "❌ BUILD FAILED"
    exit 1
fi
```

Make it executable:
```bash
chmod +x build-app.sh
./build-app.sh
```

## Success Checklist

- [ ] Java 17 installed
- [ ] Android SDK installed
- [ ] Environment variables set
- [ ] Gradle build successful
- [ ] APK file created
- [ ] APK transferred to phone
- [ ] App installed on phone
- [ ] WEQX stream added
- [ ] Stream plays with metadata
- [ ] Android Auto working

## You're Done! 🎉

You now have:
- ✅ Custom Android app built on Linux Mint
- ✅ APK file ready to install
- ✅ No ads, open source, fully customizable
- ✅ Works with Android Auto
- ✅ Shows WEQX metadata

Enjoy your ad-free radio streaming!
