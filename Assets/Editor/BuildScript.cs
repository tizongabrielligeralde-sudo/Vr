using UnityEditor;
using UnityEngine;

public static class BuildScript
{
    public static void BuildApk()
    {
        string[] scenes = { "Assets/Scenes/MainArena.unity" };
        BuildPipeline.BuildPlayer(
            scenes,
            "Builds/VRBoxing.apk",
            BuildTarget.Android,
            BuildOptions.None
        );
        Debug.Log("Built Builds/VRBoxing.apk");
    }
}
