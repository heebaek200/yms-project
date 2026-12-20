# 🎬 YMS · YouTube Management System

YMS(YouTube Management System)는 **유튜브 크리에이터와 편집자·썸네일 작업자가 영상 제작 과정을 함께 관리하는 협업 서비스**입니다. 약 6년간 유튜브 채널 운영과 프리랜서 영상 편집을 병행하면서, 편집자로서는 어떤 작업이 정산 대상인지, 운영자로서는 영상 한 편에 얼마가 들었는지 한눈에 확인하고 싶었습니다. YMS에서는 영상마다 작업을 나눠 담당자와 마감을 정하고, 프로젝트 채팅에서 수정 사항을 논의한 뒤 검수를 진행합니다. 검수를 통과한 작업의 금액은 작업자 정산과 제작비 계산에 함께 쓰입니다. 운영자는 광고·협찬·제휴·상품 판매·YouTube 수익을 직접 기록하고 **프로젝트별 손익과 투자수익률**(ROI)을 비교할 수 있습니다. 여러 편이 한 건의 협찬 계약에 속하면 프로젝트 그룹으로 묶어 전체 손익도 확인할 수 있습니다. PHP와 jQuery로 쌓은 웹 개발 실무 경험을 살려 Spring Boot와 React로 YMS를 구현하고 AWS EC2에 배포했습니다.

**개인 프로젝트** · [이희백](https://github.com/heebaek200) · 2026.07.22 기획 시작 · 설계, 개발, 배포 담당

<table width="100%">
  <tr>
    <td align="center" width="33%">
      <a href="#주요-기능과-사용자-시나리오">🎬<br><strong>사용자 시나리오</strong></a><br>
      작업 배정부터 정산까지
    </td>
    <td align="center" width="33%">
      <a href="#설계-문서와-리팩토링">📐<br><strong>설계 개편</strong></a><br>
      제작팀 중심의 SaaS 설계
    </td>
    <td align="center" width="33%">
      <a href="#프론트엔드와-백엔드를-다르게-개발한-이유">🧭<br><strong>개발 방식</strong></a><br>
      이슈와 명세의 활용
    </td>
  </tr>
  <tr>
    <td align="center" width="33%">
      <a href="#팀-프로젝트를-위해-yms에서-먼저-시도한-것들">🤝<br><strong>팀 프로젝트 적용</strong></a><br>
      협업 절차와 공통 API
    </td>
    <td align="center" width="33%">
      <a href="#트러블슈팅과-기술적-의사결정">🛠️<br><strong>트러블슈팅</strong></a><br>
      채널 운영에서 찾은 문제
    </td>
    <td align="center" width="33%">
      <a href="#로컬-구동-방법">🚀<br><strong>로컬 실행</strong></a><br>
      서버와 화면 실행 방법
    </td>
  </tr>
</table>

[![모먼트 제작팀의 월간 일정, 오늘 마감인 두 작업과 검수 요청 알림](docs/images/scenarios/00-schedule.png)](docs/images/scenarios/06-dashboard.png)

## 👥 사용자 역할과 권한

같은 영상 편집자도 A팀에서는 관리자, B팀에서는 일반 멤버일 수 있습니다. **직무, 제작팀 권한, 프로젝트 참여 권한**을 따로 관리합니다.

| 구분 | 값 | 결정하는 범위 |
| --- | --- | --- |
| 전문 역할 | 크리에이터, 기획자, 작가, 촬영 담당, 영상 편집자, 썸네일 디자이너 | 복수 선택 가능. 프로필과 담당자 검색에 사용 |
| 제작팀 소유자 | `OWNER` | 관리자 권한을 포함하며 멤버의 제작팀 권한을 변경. 활성 소유자를 최소 한 명 유지 |
| 제작팀 관리자 | `ADMIN` | 멤버 초대와 일반 멤버 제외, 채널·프로젝트·비용·수익·팀 정산 관리 |
| 제작팀 멤버 | `MEMBER` | 프로젝트 생성, 참여 프로젝트 이용, 개인 정산 조회 |
| 프로젝트 참여자 | `EDIT` · `VIEW` | `EDIT`는 작업 배정·수정, `VIEW`는 조회. 채팅은 둘 다 가능 |

프로젝트 생성자는 해당 프로젝트의 소유자이자 `EDIT` 참여자가 됩니다. 제작팀 재무 분석은 `OWNER`와 `ADMIN`만 볼 수 있고, 관리자도 채팅을 보려면 해당 프로젝트에 참여해야 합니다. [권한 규칙](https://github.com/heebaek200/yms-project/blob/main/docs/design/요구사항.md)

<a name="주요-기능과-사용자-시나리오"></a>

## 🎞️ 주요 기능과 사용자 시나리오

가상 제작팀 **모먼트**가 인터뷰 시리즈 **서울의 작은 가게들** 중 **연남동 독립서점** 편을 제작합니다. 아래 화면은 로컬에서 시연용 계정 세 개로 촬영했습니다. 메일 발송과 YouTube API 응답은 Mock으로 대체했습니다.

### 🤝 1. 제작팀에 합류하기

한서윤이 제작팀을 만들고 편집자 김지호와 디자이너 이하린을 초대합니다. 두 사람은 초대받은 이메일로 가입하고 전문 역할을 선택한 뒤 초대를 수락합니다.

<details>
<summary>로그인 · 프로필 · 초대 수락 · 멤버 · 채널 · 작업 종류</summary>

| 계정으로 로그인 | 전문 역할 설정 |
| --- | --- |
| ![이메일과 Google 로그인 화면](docs/images/scenarios/01-login.png) | ![크리에이터와 콘텐츠 기획자를 함께 선택한 프로필](docs/images/scenarios/02-profile.png) |
| **초대받은 제작팀 확인** | **참여 멤버와 초대 관리** |
| ![모먼트 제작팀 초대 수락 화면](docs/images/scenarios/03-invitation.png) | ![멤버 세 명의 전문 역할과 제작팀 권한](docs/images/scenarios/04-members.png) |
| **담당 채널 등록** | **제작팀 작업 종류 설정** |
| ![운영 중인 채널 두 개](docs/images/scenarios/05-channel.png) | ![기본 작업 종류와 추가로 등록한 기획·촬영·편집·썸네일 디자인·자막 검수](docs/images/scenarios/05-task-types.png) |

</details>

### 📅 2. 작업을 배정하고 오늘의 마감 확인하기

한서윤은 편집과 색 보정에 22만 원, 썸네일 제작에 8만 원을 배정합니다. 김지호가 편집본 검토를 요청하면 한서윤은 완료된 썸네일과 검토 중인 편집 작업을 같은 화면에서 확인하고 승인하거나 반려합니다.

![연남동 독립서점 편의 담당자, 일정, 지급 예정 금액과 검수 상태](docs/images/scenarios/10-tasks.png)

<details>
<summary>대시보드 · 프로젝트 목록과 상세 · 참여자 관리</summary>

![마감과 검수 요청, 일정, 프로젝트별 진척률과 작업자별 업무량](docs/images/scenarios/06-dashboard.png)

![진행 단계별 프로젝트 네 건](docs/images/scenarios/07-projects.png)

![연남동 독립서점의 제작 일정과 기획 내용](docs/images/scenarios/08-project.png)

![프로젝트 소유자와 편집 권한을 받은 두 참여자](docs/images/scenarios/09-project-members.png)

</details>

### 💬 3. 프로젝트 채팅에서 수정 사항 확인하기

한서윤은 영상 2분 15초에 나오는 책 제목을 더 오래 보여 달라고 요청합니다. 김지호는 표지 장면을 2초 늘리고 검토를 요청합니다. 이 대화는 다른 영상의 피드백과 섞이지 않도록 프로젝트에 남습니다.

<details>
<summary>작업 배정 알림 · 프로젝트별 메신저</summary>

![김지호가 받은 프로젝트별 작업 배정 알림](docs/images/scenarios/11-notifications.png)

![세 명이 편집본과 썸네일을 확인하는 채팅방](docs/images/scenarios/12-chat.png)

</details>

### 💸 4. 정산을 확정하고 내 지급 내역 확인하기

관리자는 기간과 작업자를 선택해 완료된 작업을 정산합니다. 관리자가 실제 지급 후 상태를 `지급 완료`로 바꾸면 김지호는 `내 정산`에서 편집비 22만 원을 확인합니다. 계좌이체는 YMS 외부에서 진행합니다.

| 편집자의 프로젝트 채팅 | 편집자의 내 정산 |
| --- | --- |
| ![모바일에서 확인한 편집 요청과 답변](docs/images/scenarios/21-mobile-chat.png) | ![편집자 본인의 지급 완료 금액 22만 원](docs/images/scenarios/20-mobile-settlement.png) |

<details>
<summary>관리자와 작업자의 정산 화면 비교</summary>

![관리자가 확정한 편집비와 썸네일비, 정산 항목과 상태 이력](docs/images/scenarios/15-team-settlement.png)

![작업자에게 표시되는 본인 지급 내역](docs/images/scenarios/16-my-settlement.png)

</details>

### 📊 5. 영상 반응과 제작 손익 확인하기

공개 영상의 조회수·좋아요·댓글은 게시물별로 동기화합니다. 손익은 완료한 작업의 지급액과 장부에 입력한 비용·수익으로 계산합니다.

| 연남동 독립서점 | 계산 | 결과 |
| --- | --- | ---: |
| 제작비 | 편집 22만 원 + 썸네일 8만 원 + 장비·음원·교통 10만 원 | 40만 원 |
| 수익 | 협찬 60만 원 + 제휴 12만 원 + 책갈피 판매 8만 원 | 80만 원 |
| 손익 | 수익 80만 원 − 제작비 40만 원 | **40만 원** |
| ROI | 손익 40만 원 ÷ 제작비 40만 원 × 100 | **100%** |

[![연남동 독립서점 편의 손익과 수익 유형별 구성](docs/images/scenarios/18-analytics.png)](docs/images/scenarios/18-analytics.png)

<details>
<summary>YouTube 공개 지표 · 비용과 수익 장부 · 시리즈 전체 현황</summary>

![YouTube 공개 지표 중 조회수 42회, 좋아요 0개, 댓글 미집계를 구분한 화면](docs/images/scenarios/17-youtube.png)

| 작업자 지급액 외 직접 비용 | 직접 입력한 수익 |
| --- | --- |
| ![장비 대여, 음원 사용권, 교통비](docs/images/scenarios/13-expenses.png) | ![협찬, 제휴 수수료, 책갈피 판매](docs/images/scenarios/14-revenues.png) |

![연결된 프로젝트 세 편과 시리즈에 직접 등록한 협찬 및 음원 비용](docs/images/scenarios/19-project-group.png)

</details>

<a name="설계-문서와-리팩토링"></a>

## 📐 설계 문서와 리팩토링

9월에 [블로그](https://heebaek.tistory.com/)에 연재한 초기 설계를 [저장소로 옮기면서](https://github.com/heebaek200/yms-project/issues/29#issuecomment-5759017425) 제작팀 합류부터 검수·정산·손익 분석까지 한 작업의 흐름을 따라 요구사항, 와이어프레임 12개, ERD와 API 명세를 다시 작성했습니다.

예를 들어 **편집비를 제작비에 반영하는 시점**을 정해야 했습니다. 지급일을 기준으로 삼으면 정산이 늦어질수록 완료한 영상의 비용이 실제보다 적게 보입니다. 그래서 [작업을 완료한 날에 비용을 한 번만 반영](https://github.com/heebaek200/yms-project/blob/main/docs/design/데이터베이스%20설계%20및%20ERD.md#scr-12-재무-집계)하고, 정산에는 같은 작업의 지급 이력을 남깁니다.

[설계 문서 목록](https://github.com/heebaek200/yms-project/blob/main/docs/index.md) · [요구사항](https://github.com/heebaek200/yms-project/blob/main/docs/design/요구사항.md) · [사용자 시나리오](https://github.com/heebaek200/yms-project/blob/main/docs/design/사용자%20시나리오%20및%20예외사항.md) · [화면 설계](https://github.com/heebaek200/yms-project/blob/main/docs/design/화면%20설계.md) · [와이어프레임](https://github.com/heebaek200/yms-project/blob/main/docs/design/wireframes/index.html) · [DB와 ERD](https://github.com/heebaek200/yms-project/blob/main/docs/design/데이터베이스%20설계%20및%20ERD.md) · [REST API](https://github.com/heebaek200/yms-project/blob/main/docs/design/REST%20API%20명세.md)

<a name="프론트엔드와-백엔드를-다르게-개발한-이유"></a>

## 🧭 프론트엔드와 백엔드를 다르게 개발한 이유

**프로젝트 소유자가 제작팀을 떠나면 누가 프로젝트를 이어받을까?** [상세 화면을 설계하며](https://github.com/heebaek200/yms-project/issues/17#issuecomment-6287953250) 빠져 있던 인계 절차를 발견하고 [탈퇴 전에 소유권을 이전하도록 결정했습니다](https://github.com/heebaek200/yms-project/issues/17#issuecomment-6288118006).

| 구분 | 🎨 프론트엔드 · 이슈 주도 개발 | ⚙️ 백엔드 · 명세 주도 개발 |
| --- | --- | --- |
| 선택 기준 | 사용 흐름을 직접 따라가며 요구사항을 구체화할 때 | 여러 기능에서 같은 업무 규칙을 지켜야 할 때 |
| 소유권 이전 | [멤버 목록에서 프로젝트로 이동](https://github.com/heebaek200/yms-project/pull/66)해 소유권을 넘기는 흐름을 Mock으로 구현 | 탈퇴와 멤버 제외에 [같은 인계 조건](https://github.com/heebaek200/yms-project/blob/main/docs/design/요구사항.md#req-02-04-멤버-관리)을 적용해 프로젝트에 소유자가 남도록 보장 |
| 변경 관리 | 이슈에서 결정한 정책이 다른 화면과 [API 명세에 미치는 영향](https://github.com/heebaek200/yms-project/pull/99)을 추적 | 명세에서 빠진 조건이 여러 기능에 영향을 주므로 구현 전 예외까지 정의 |

백엔드에서는 [권한과 트랜잭션 범위](https://github.com/heebaek200/yms-project/issues/80)를 먼저 정해 AI에 [도메인 구현](https://github.com/heebaek200/yms-project/issues/82)을 일괄 요청했습니다. 기능마다 같은 규칙을 다시 설명할 필요가 줄었고, [코드 리뷰](https://github.com/heebaek200/yms-project/issues/82#issuecomment-7756758351)에서도 같은 명세를 기준으로 구현 결과를 판단할 수 있었습니다.

<a name="팀-프로젝트를-위해-yms에서-먼저-시도한-것들"></a>

## 🤝 팀 프로젝트를 위해 YMS에서 먼저 시도한 것들

팀에 제안할 협업 방식을 익히기 위해 8월부터 YMS에서 GitHub Projects로 이슈를 관리하고 이슈별로 PR을 검토했습니다. 11월 팀 프로젝트 [다 같이 키우는 생명체](https://github.com/heebaek200/shared-creature-game)에서는 이 경험을 바탕으로 역할 분담과 리뷰 기준을 정했습니다.

| 주제 | YMS에서 먼저 해 본 일 | 팀 프로젝트에 적용한 방식 |
| --- | --- | --- |
| 이슈와 PR | [반려 후 재검수까지 완료 조건에 포함](https://github.com/heebaek200/yms-project/issues/18)하고 [PR](https://github.com/heebaek200/yms-project/pull/67)에서 확인 | [이슈](https://github.com/heebaek200/shared-creature-game/issues/17)와 [PR](https://github.com/heebaek200/shared-creature-game/pull/63)을 연결해 담당 범위와 선행 작업을 공유 |
| 설계 문서와 와이어프레임 | 사용 흐름을 [HTML·CSS 와이어프레임](https://github.com/heebaek200/yms-project/blob/main/docs/design/wireframes/index.html)으로 구체화 | [요구사항·업무 규칙·API 계약을 구분](https://github.com/heebaek200/shared-creature-game/pull/46)하고 [화면 예시](https://github.com/heebaek200/shared-creature-game/pull/53)를 공유 |
| Mock과 공통 API | [공통 클라이언트](https://github.com/heebaek200/yms-project/pull/41)로 응답·오류 처리를 통일하고 Mock으로 화면 개발 | [Mock 모드와 서버 연동 예제](https://github.com/heebaek200/shared-creature-game/pull/10)를 함께 제공해 API 완성 전에도 화면 개발 가능 |

<a name="트러블슈팅과-기술적-의사결정"></a>

## 🛠️ 트러블슈팅과 기술적 의사결정

YMS는 채널을 운영하고 편집을 맡으면서 제가 직접 쓰고 싶었던 도구입니다. 매일 저녁에는 어떤 작업을 먼저 끝내야 할지, 영상을 올린 뒤에는 다음 편에도 그만큼 시간과 비용을 들일 가치가 있을지 판단해야 했습니다.

### 📅 매일 다시 정리하던 마감 일정을 작업 기록과 연결했습니다

채널을 운영할 때는 매일 관련 채널 약 200개를 살피며 참고할 장면을 기록했습니다. 저녁이면 진행 중인 편집과 마감할 일을 다시 주 단위로 정리했습니다. **작업을 진행하면서 남긴 기록이 그대로 일정표가 되면 어떨까?**

편집자가 YMS에서 검수를 요청하면 같은 작업 기록으로 [마감 일정과 검수 요청 현황](docs/images/scenarios/06-dashboard.png)을 갱신합니다. 운영자는 오늘 마감할 작업을 바로 열고, 편집자는 같은 달력에서 자기 작업만 볼 수 있습니다.

### 🎞️ 원본 17개가 영상 두 편이 될 때, 무엇을 한 건으로 셀까

18명이 함께한 방송을 편집하면서 각 참여자의 시점으로 녹화한 원본 17개를 대조했습니다. 약 68시간 분량을 20분짜리 영상 두 편을 만들었습니다. 그런데 [YMS 초기 설계](https://github.com/heebaek200/yms-project/issues/17#issuecomment-6327684512)에서는 프로젝트 하나에 YouTube 영상 하나만 연결할 수 있었습니다.

한 번 촬영해 본편과 쇼츠를 만들 수도 있고, 여러 촬영분을 합쳐 한 편으로 내보낼 수도 있습니다. 그래서 **제작 프로젝트와 완성된 콘텐츠를 다대다로 연결**했습니다. 업로드 이력도 별도로 두어 수정본을 다시 올려도 기존 게시물의 조회수와 게시 기록을 보존합니다.

### 📊 2주를 들인 영상의 조회수가 기대에 못 미쳤습니다

두 편을 만드는 데 약 2주가 걸렸지만 시청자 반응은 기대에 못 미쳤습니다. 다음에는 시청자 반응이 좋았던 장면을 먼저 골라 10분짜리 하이라이트로 편집했습니다. 이 영상은 게시 후 일주일 만에 수십만 조회수를 기록했습니다.

영상에 대한 반응을 보고 소재를 고를 수는 있어도, [조회수와 단가로 추정한 수익](https://github.com/heebaek200/yms-project/issues/14)만으로는 **다음 편의 제작 예산**을 정하기 어려웠습니다. 그래서 [조회수·좋아요·댓글](docs/images/scenarios/17-youtube.png)은 게시물별로 보여 주고, [제작 손익](docs/images/scenarios/18-analytics.png)은 장부에 기록한 수익과 비용, 완료한 작업의 지급액으로 계산했습니다.

### 🏗️ 토이 프로젝트를 SaaS로 전환하면서 데이터의 소유 주체를 다시 정했습니다

처음에는 Spring Boot와 React를 익히기 위해 YMS를 만들었습니다. 강사의 조언을 계기로 실제 배포를 목표로 삼으면서, 한 사람이 여러 제작팀에 참여하는 상황부터 다시 살폈습니다.

**자기 채널을 운영하는 편집자가 다른 팀에서도 장부를 볼 수 있어야 할까?** 직무만으로는 답할 수 없었습니다. 채널과 장부는 제작팀에 귀속시키고, 관리 권한은 팀별로, 편집 권한은 프로젝트별로 부여했습니다. 같은 계정으로도 자기 팀에서는 전체 손익을, 일반 멤버로 참여한 팀에서는 본인 정산을 확인할 수 있습니다.

개인 크리에이터에게는 팀 단위의 관리 절차가 부담이 될 수 있어 [프로젝트 그룹](https://github.com/heebaek200/yms-project/blob/main/docs/design/요구사항.md#req-04-01-선택적-프로젝트-그룹-생성)을 선택 사항으로 뒀습니다. 한 편만 제작할 때는 그룹을 만들지 않아도 협업과 손익 분석을 모두 이용할 수 있습니다.

### 👥 혼자 쓰던 협업 방식을 팀에 도입하자 무엇이 달라졌나

혼자 개발할 때는 제가 이슈를 쓰고 직접 구현했습니다. 팀을 맡자 팀원들은 **담당 이슈를 어디서 찾는지, 선행 작업을 기다리는 동안 무엇을 하면 되는지** 물었습니다. 채팅에 남긴 답변도 다른 대화에 묻혔습니다.

YMS 보드를 예시로 팀원이 첫 이슈를 맡아 PR을 보내기까지의 절차를 GitHub Wiki에 정리했습니다. 9월 팀 실습에서는 각자 보드로 진행 상황을 파악할 수 있었습니다. PR 리뷰는 요구사항 충족 여부와 팀원 간 작업 충돌에 집중했습니다.

11월에는 팀원이 담당 이슈만 읽고 구현을 시작할 수 있게 API 명세를 이슈마다 복사했습니다. 응답 필드가 바뀔 때마다 여러 복사본을 고쳐야 했습니다. 이 경험을 반영해 YMS 백엔드에서는 [REST 명세](https://github.com/heebaek200/yms-project/blob/main/docs/design/REST%20API%20명세.md) 한 곳에 요청과 응답을 정의하고, 요구사항별로 해당 절을 링크했습니다.

## 🧰 주요 기술 스택

개발에 복귀하면서 PHP와 jQuery로 쌓은 실무 경험을 Java와 TypeScript 환경으로 넓혔습니다. **Spring Boot**를 선택한 이유는 인증과 트랜잭션 처리를 공통화하고 업무 규칙을 서비스 계층에 모을 수 있기 때문입니다. **React**는 제작팀이나 권한이 바뀔 때 여러 컴포넌트가 같은 상태를 기준으로 갱신된다는 점에서 YMS에 적합했습니다.

<table width="100%">
  <tr>
    <td width="50%" valign="top">
      <strong>☕ Spring Boot · Spring Security</strong><br>
      <em>검토한 금액과 확정 금액의 일치</em>
      <p>인증은 Spring Security에 맡기고, 정산 권한과 지급액을 확인해 확정하는 과정은 하나의 트랜잭션으로 묶었습니다. 초안 작성 후 금액이 바뀌면 확정을 중단하고 재계산을 요청합니다.</p>
      <a href="https://github.com/heebaek200/yms-project/blob/main/yms-backend/src/main/java/com/yms/settlement/service/SettlementWriteService.java">정산 확정 로직 ↗</a>
    </td>
    <td width="50%" valign="top">
      <strong>⚛️ React · TypeScript</strong><br>
      <em>팀 전환 시 이전 팀의 정보가 남지 않도록</em>
      <p>대시보드의 일정과 운영 현황은 제작팀과 역할 정보를 공유합니다. A팀 관리자가 B팀에 일반 멤버로 들어가면 B팀의 일정이 표시되고 A팀의 운영 현황은 사라집니다.</p>
      <a href="https://github.com/heebaek200/yms-project/blob/main/yms-frontend/src/pages/DashboardPage.tsx">대시보드 상태 관리 ↗</a>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>🎨 바닐라 CSS</strong><br>
      <em>화면별 배치와 공통 디자인의 분리</em>
      <p>Bootstrap과 Tailwind CSS도 검토했습니다. 달력과 정산표에 공통으로 쓰는 UI는 React 컴포넌트와 CSS 변수로 관리할 수 있어 바닐라 CSS를 택했습니다. 프레임워크 의존성을 줄이는 대신 반응형 배치는 직접 관리합니다.</p>
      <a href="https://github.com/heebaek200/yms-project/blob/main/yms-frontend/src/index.css">공통 스타일 ↗</a>
    </td>
    <td width="50%" valign="top">
      <strong>🗄️ MySQL · Flyway</strong><br>
      <em>같은 작업의 중복 정산 방지</em>
      <p>두 관리자가 동시에 정산해도 한 작업이 한 번만 포함되도록 MySQL에 고유 제약을 뒀습니다. Flyway로 스키마 변경 이력을 관리해 개발·배포 환경에 같은 제약을 적용합니다.</p>
      <a href="https://github.com/heebaek200/yms-project/blob/main/docs/design/데이터베이스%20설계%20및%20ERD.md">데이터베이스 설계 ↗</a>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>💬 WebSocket · STOMP · REST</strong><br>
      <em>실시간 피드백과 대화 이력 보존</em>
      <p>검수 의견을 바로 주고받기 위해 WebSocket을 선택하고 STOMP로 프로젝트 대화와 개인 알림을 구분했습니다. 연결이 끊긴 동안의 대화는 REST로 다시 불러옵니다.</p>
      <a href="https://github.com/heebaek200/yms-project/blob/main/docs/design/REST%20API%20명세.md#100-stomp-연결과-구독-복구">구독 복구 절차 ↗</a>
    </td>
    <td width="50%" valign="top">
      <strong>📦 Docker Compose · GHCR</strong><br>
      <em>단일 서버의 운영비와 복구 전략</em>
      <p>운영비를 고려해 EC2 한 대에 웹·API·DB를 배치했습니다. Docker Compose로 실행 환경을 재현하고, 배포에 문제가 생기면 GHCR에 보관한 웹과 API를 호환되는 이전 조합으로 되돌립니다.</p>
      <a href="https://github.com/heebaek200/yms-project/blob/main/docs/deployment.md">배포와 복구 ↗</a>
    </td>
  </tr>
</table>

### 📋 영역별 기술과 적용 기능

| 영역 | 기술 | 사용한 곳 |
| --- | --- | --- |
| 화면 | React 19, TypeScript, Vite, React Router, FullCalendar, 바닐라 CSS | 제작팀 전환, 필터·상세 경로 복원, 작업 일정 |
| 통신 | Axios, WebSocket, STOMP | 업무 API, 프로젝트 채팅과 개인 알림 |
| 서버 | Java 21, Spring Boot 4.2, Spring Security, Spring Data JPA | 인증, 소속·참여 권한 검사, 트랜잭션 관리 |
| 데이터 | MySQL 8.4, Flyway | 작업·정산 제약, 스키마 변경 이력 |
| 외부 연동 | Google OIDC, SMTP, YouTube Data API | 로그인과 계정 연결, 가입 확인과 초대, 공개 영상 정보 조회 |
| 운영 | GitHub Actions, GHCR, Docker Compose, Caddy, AWS EC2 | 빌드와 이미지 배포, HTTPS와 이전 버전 복구 |

## 🗂️ 프로젝트 구조

```text
yms-project/
├── yms-frontend/
│   └── src/
│       ├── pages/ · components/     화면과 공통 UI
│       ├── routes/ · contexts/      접근 조건과 제작팀 선택
│       └── api/ · realtime/         REST 요청과 실시간 구독
├── yms-backend/
│   └── src/
│       ├── main/java/com/yms/       공통 기반과 업무별 패키지
│       └── main/resources/db/       Flyway 마이그레이션과 로컬 시드
├── docs/                            설계 문서와 와이어프레임
├── .github/workflows/               빌드·릴리스
└── deploy/                          배포·백업·복구
```

### 🗃️ 요약 ERD

```mermaid
erDiagram
    users ||--o{ workspace_members : joins
    workspaces ||--o{ workspace_members : contains
    workspaces ||--o{ video_projects : owns
    project_groups o|--o{ video_projects : groups
    workspace_members ||--o{ project_members : participates
    video_projects ||--o{ project_members : includes
    project_members ||--o{ project_tasks : performs
    video_projects ||--o{ project_tasks : contains
    workspace_members ||--o{ settlements : receives
    settlements ||--o{ settlement_items : includes
    project_tasks ||--o| settlement_items : settled_as
    video_projects ||--o{ project_video_contents : contributes
    video_contents ||--|{ project_video_contents : links
    video_contents ||--o{ youtube_publications : published_as
    youtube_publications ||--o| video_performances : measures
```

[전체 ERD와 테이블 제약](https://github.com/heebaek200/yms-project/blob/main/docs/design/데이터베이스%20설계%20및%20ERD.md) · [클래스 다이어그램](https://github.com/heebaek200/yms-project/blob/main/docs/class-diagram.md)

### 🔗 주요 URL 및 API 매핑

| 화면 | 브라우저 경로 | 대표 요청 |
| --- | --- | --- |
| 로그인 | `/` | `POST /api/auth/login` |
| 프로필 | `/profile-setup` | `PATCH /api/users/me/profile` |
| 제작팀 선택 | `/workspaces` | `GET /api/workspaces` |
| 멤버 관리 | `/workspace/settings?tab=members` | `GET /api/workspaces/{workspaceId}/members` |
| 대시보드 | `/dashboard` | `GET /api/workspaces/{workspaceId}/dashboard/schedule` |
| 프로젝트 그룹 | `/project-groups` | `GET /api/workspaces/{workspaceId}/project-groups` |
| 프로젝트 | `/projects` | `POST /api/workspaces/{workspaceId}/projects` |
| 작업 검수 | `/projects/:projectId/tasks` | `PATCH /api/projects/{projectId}/tasks/{taskId}/status` |
| 동영상 지표 | `/projects/:projectId/videos` | `POST /api/youtube-publications/{publicationId}/sync` |
| 메신저 | `/messenger` | `GET /api/projects/{projectId}/messages` |
| 비용·수익 | `/finance` | `GET /api/workspaces/{workspaceId}/expenses` <br> `GET /api/workspaces/{workspaceId}/revenues` |
| 정산 관리 | `/workspace/settlements` | `POST /api/workspaces/{workspaceId}/settlements` |
| 내 정산 | `/my/settlements` | `GET /api/users/me/settlements?workspaceId={workspaceId}` |
| 재무 분석 | `/analytics` | `GET /api/workspaces/{workspaceId}/analytics` |

[전체 REST API 및 실시간 통신 명세](https://github.com/heebaek200/yms-project/blob/main/docs/design/REST%20API%20명세.md)

<a name="로컬-구동-방법"></a>

## 🚀 로컬 구동 방법

Java 21, Node.js 24.22.1, npm 11, MySQL 8.4를 사용합니다. 아래 명령은 Windows PowerShell과 저장소 루트 기준입니다.

### ☕ 백엔드

1. 로컬 MySQL에 `yms_local` 데이터베이스와 해당 DB 전용 사용자를 준비합니다.
2. [환경변수 예시](https://github.com/heebaek200/yms-project/blob/main/yms-backend/.env.example)를 보고 실행 프로세스에 `SPRING_PROFILES_ACTIVE=local`, DB 접속 정보와 `AUTH_RATE_LIMIT_HMAC_KEY`를 설정합니다. 키는 최초 한 번 생성한 32바이트 난수의 패딩 포함 표준 Base64 값을 같은 DB에서 계속 사용합니다.
3. 이메일 가입에는 SMTP와 발신 주소가 필요합니다. Google 로그인에는 OAuth 클라이언트를, 실제 공개 영상 조회에는 YouTube Data API 키를 [연동 설정](https://github.com/heebaek200/yms-project/blob/main/docs/design/배포%20설계.md)에 따라 준비합니다.
4. 선택 사항으로 `YMS_LOCAL_SEED_ENABLED=true`를 지정하면 로컬 전용 [샘플 데이터](https://github.com/heebaek200/yms-project/blob/main/yms-backend/src/main/resources/db/seed/local.sql)를 넣습니다. 위 스크린샷은 별도의 시연 데이터로 촬영했습니다.

```powershell
cd yms-backend
.\gradlew.bat bootRun
```

[서버 준비 상태](http://127.0.0.1:8081/actuator/health/readiness)가 `UP`인지 확인합니다.

### 🌐 프론트엔드

다른 터미널에서 실행합니다.

```powershell
cd yms-frontend
npm ci
npm run dev
```

[http://localhost:5173](http://localhost:5173)에서 접속합니다. Vite가 `/api`와 `/ws`를 `127.0.0.1:8081`로 전달합니다.

[프론트엔드 환경](https://github.com/heebaek200/yms-project/blob/main/yms-frontend/README.md) · [백엔드 실행](https://github.com/heebaek200/yms-project/blob/main/yms-backend/README.md) · [배포와 복구](https://github.com/heebaek200/yms-project/blob/main/docs/deployment.md)
