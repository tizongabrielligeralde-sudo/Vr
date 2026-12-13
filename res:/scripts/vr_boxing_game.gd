extends Node3D

@export var camera_pivot: Node3D
@export var enemy_fist: Node3D
@export var punch_origin: Node3D
@export var player_head_target: Node3D
@export var menu_panel: Control
@export var status_label: Label

@export var gyro_sensitivity: float = 1.0
@export var enemy_speed_scale: float = 1.0
@export var use_gyro: bool = true

var player_hp: int = 100
var enemy_hp: int = 100
var in_match: bool = false
var _punch_token: int = 0

func _ready() -> void:
	show_menu()

func _process(delta: float) -> void:
	if use_gyro and camera_pivot != null:
		var gyro: Vector3 = Input.get_gyroscope()
		camera_pivot.rotate_y(-gyro.y * gyro_sensitivity * delta)
		camera_pivot.rotate_x(-gyro.x * gyro_sensitivity * delta)
		camera_pivot.rotation.x = clamp(camera_pivot.rotation.x, deg_to_rad(-75.0), deg_to_rad(75.0))

func recenter_head() -> void:
	if camera_pivot != null:
		camera_pivot.rotation = Vector3.ZERO

func set_gyro_sensitivity(value: float) -> void:
	gyro_sensitivity = value

func set_enemy_speed_scale(value: float) -> void:
	enemy_speed_scale = value

func start_game() -> void:
	player_hp = 100
	enemy_hp = 100
	in_match = true
	_punch_token += 1
	if menu_panel != null:
		menu_panel.visible = false
	_set_status("Fight! Watch for FAST or SLOW punches.")
	_enemy_punch_loop(_punch_token)

func show_menu() -> void:
	in_match = false
	_punch_token += 1
	if menu_panel != null:
		menu_panel.visible = true
	_set_status("Menu - Adjust settings or press Start.")

func _enemy_punch_loop(token: int) -> void:
	while in_match and token == _punch_token and player_hp > 0 and enemy_hp > 0:
		var is_fast: bool = randf() > 0.5
		var windup_time: float = (0.22 if is_fast else 0.75) / max(enemy_speed_scale, 0.2)
		var strike_time: float = (0.14 if is_fast else 0.55) / max(enemy_speed_scale, 0.2)
		var return_time: float = (0.20 if is_fast else 0.50) / max(enemy_speed_scale, 0.2)
		var rest_time: float = randf_range(0.45, 1.25)

		_set_status("FAST PUNCH!" if is_fast else "SLOW PUNCH...")

		var start_pos: Vector3 = punch_origin.global_position
		var windup_pos: Vector3 = start_pos - punch_origin.global_transform.basis.z * 0.35
		var target_pos: Vector3 = player_head_target.global_position if player_head_target != null else start_pos + punch_origin.global_transform.basis.z * 1.4

		await _move_fist(enemy_fist, start_pos, windup_pos, windup_time, token)
		if not in_match or token != _punch_token:
			return

		await _move_fist(enemy_fist, windup_pos, target_pos, strike_time, token)
		if not in_match or token != _punch_token:
			return

		if player_head_target != null and enemy_fist.global_position.distance_to(player_head_target.global_position) < 0.35:
			var dmg: int = 12 if is_fast else 20
			_damage_player(dmg)

		await _move_fist(enemy_fist, enemy_fist.global_position, start_pos, return_time, token)
		if not in_match or token != _punch_token:
			return

		await get_tree().create_timer(rest_time).timeout

func _move_fist(fist: Node3D, from_pos: Vector3, to_pos: Vector3, duration: float, token: int) -> void:
	if fist == null:
		return
	var elapsed: float = 0.0
	while elapsed < duration and in_match and token == _punch_token:
		elapsed += get_process_delta_time()
		var t: float = clamp(elapsed / max(duration, 0.001), 0.0, 1.0)
		fist.global_position = from_pos.lerp(to_pos, t)
		await get_tree().process_frame
	if token == _punch_token:
		fist.global_position = to_pos

func _damage_player(amount: int) -> void:
	player_hp = max(0, player_hp - amount)
	_set_status("Hit! You: %d HP | Bot: %d HP" % [player_hp, enemy_hp])
	if player_hp <= 0:
		_set_status("KO! Bot wins.")
		show_menu()

func damage_enemy(amount: int) -> void:
	enemy_hp = max(0, enemy_hp - amount)
	_set_status("Nice hit! You: %d HP | Bot: %d HP" % [player_hp, enemy_hp])
	if enemy_hp <= 0:
		_set_status("Victory! Bot knocked out.")
		show_menu()

func _set_status(text: String) -> void:
	if status_label != null:
		status_label.text = text
