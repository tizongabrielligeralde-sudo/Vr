using System.Collections;
using UnityEngine;
using UnityEngine.UI;

public class VRBoxingGame : MonoBehaviour
{
    [Header("Head & Gyroscope")]
    public Transform headRoot;
    public float gyroSensitivity = 1.0f;
    public bool useGyroscope = true;

    [Header("Hands & Arena")]
    public Transform leftHand;
    public Transform rightHand;
    public Transform enemyPunchOrigin;
    public Transform enemyFist;
    public Transform playerHeadTarget;

    [Header("Menus & Settings")]
    public GameObject menuCanvas;
    public Slider sensitivitySlider;
    public Slider enemySpeedSlider;
    public Text statusText;

    [Header("Player & Enemy Stats")]
    public int playerHealth = 100;
    public int enemyHealth = 100;

    private bool inMatch = false;
    private Coroutine punchLoopRoutine;

    void Start()
    {
        if (useGyroscope && SystemInfo.supportsGyroscope)
        {
            Input.gyro.enabled = true;
        }

        if (sensitivitySlider != null)
        {
            sensitivitySlider.value = gyroSensitivity;
            sensitivitySlider.onValueChanged.AddListener(val => gyroSensitivity = val);
        }

        ShowMenu();
    }

    void Update()
    {
        ApplyHeadRotation();

        if (!inMatch) return;

        // Hook your real hand-tracking joint/palm positions into leftHand and rightHand here.
        // Example fallback when testing without optical hand tracking:
        if (Input.GetMouseButtonDown(0) && rightHand != null && enemyFist != null)
        {
            float distToEnemy = Vector3.Distance(rightHand.position, enemyFist.position);
            if (distToEnemy < 1.5f)
            {
                DamageEnemy(15);
            }
        }
    }

    private void ApplyHeadRotation()
    {
        if (headRoot == null) return;

        if (useGyroscope && SystemInfo.supportsGyroscope)
        {
            Quaternion gyroAttitude = Input.gyro.attitude;
            // Convert right-handed gyro attitude to Unity left-handed space
            Quaternion converted = new Quaternion(
                -gyroAttitude.x,
                -gyroAttitude.y,
                gyroAttitude.z,
                gyroAttitude.w
            ) * Quaternion.Euler(90f, 0f, 0f);

            headRoot.localRotation = Quaternion.Slerp(
                headRoot.localRotation,
                converted,
                Time.deltaTime * 15f * gyroSensitivity
            );
        }
    }

    public void RecenterHead()
    {
        if (headRoot != null)
        {
            headRoot.localRotation = Quaternion.identity;
        }
    }

    public void StartGame()
    {
        playerHealth = 100;
        enemyHealth = 100;
        inMatch = true;
        if (menuCanvas != null) menuCanvas.SetActive(false);

        UpdateStatus("Fight! Watch the punch speed.");
        if (punchLoopRoutine != null) StopCoroutine(punchLoopRoutine);
        punchLoopRoutine = StartCoroutine(EnemyPunchLoop());
    }

    public void ShowMenu()
    {
        inMatch = false;
        if (punchLoopRoutine != null) StopCoroutine(punchLoopRoutine);
        if (menuCanvas != null) menuCanvas.SetActive(true);
        UpdateStatus("Menu - Adjust settings or press Start.");
    }

    private IEnumerator EnemyPunchLoop()
    {
        while (inMatch && playerHealth > 0 && enemyHealth > 0)
        {
            float baseSpeedScale = enemySpeedSlider != null ? enemySpeedSlider.value : 1.0f;

            // Randomly choose between a FAST punch or a SLOW punch
            bool fastPunch = Random.value > 0.5f;
            float windUpTime = fastPunch ? 0.22f : 0.75f;
            float strikeDuration = fastPunch ? 0.14f : 0.55f;
            float returnDuration = fastPunch ? 0.20f : 0.50f;
            float pauseAfter = Random.Range(0.45f, 1.25f);

            windUpTime /= baseSpeedScale;
            strikeDuration /= baseSpeedScale;
            returnDuration /= baseSpeedScale;

            UpdateStatus(fastPunch ? "FAST PUNCH!" : "SLOW PUNCH...");

            // Telegraph / wind-up
            Vector3 startPos = enemyPunchOrigin.position;
            Vector3 windUpPos = startPos - enemyPunchOrigin.forward * 0.35f;
            yield return MoveFist(enemyFist, startPos, windUpPos, windUpTime);

            // Strike toward player
            Vector3 targetPos = playerHeadTarget != null
                ? playerHeadTarget.position
                : startPos + enemyPunchOrigin.forward * 1.4f;

            yield return MoveFist(enemyFist, windUpPos, targetPos, strikeDuration);

            // Check if player dodged (e.g., moved head sideways) or got hit
            if (playerHeadTarget != null && Vector3.Distance(enemyFist.position, playerHeadTarget.position) < 0.35f)
            {
                int dmg = fastPunch ? 12 : 20; // Slower heavy punch hits harder if not dodged
                DamagePlayer(dmg);
            }

            // Pull fist back
            yield return MoveFist(enemyFist, enemyFist.position, startPos, returnDuration);

            yield return new WaitForSeconds(pauseAfter);
        }
    }

    private IEnumerator MoveFist(Transform fist, Vector3 from, Vector3 to, float duration)
    {
        if (fist == null) yield break;
        float elapsed = 0f;
        while (elapsed < duration)
        {
            elapsed += Time.deltaTime;
            float t = Mathf.Clamp01(elapsed / duration);
            fist.position = Vector3.Lerp(from, to, t);
            yield return null;
        }
        fist.position = to;
    }

    private void DamagePlayer(int amount)
    {
        playerHealth = Mathf.Max(0, playerHealth - amount);
        UpdateStatus($"Hit! Player HP: {playerHealth} | Bot HP: {enemyHealth}");
        if (playerHealth <= 0)
        {
            UpdateStatus("KO! You were knocked out.");
            ShowMenu();
        }
    }

    public void DamageEnemy(int amount)
    {
        enemyHealth = Mathf.Max(0, enemyHealth - amount);
        UpdateStatus($"Clean hit! Player HP: {playerHealth} | Bot HP: {enemyHealth}");
        if (enemyHealth <= 0)
        {
            UpdateStatus("Victory! Bot knocked out.");
            ShowMenu();
        }
    }

    private void UpdateStatus(string msg)
    {
        if (statusText != null) statusText.text = msg;
    }
}
